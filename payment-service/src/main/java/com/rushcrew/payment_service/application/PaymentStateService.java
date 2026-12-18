package com.rushcrew.payment_service.application;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.payment_service.application.result.PaymentPrepareResult;
import com.rushcrew.payment_service.application.result.PaymentResult;
import com.rushcrew.payment_service.domain.exception.PaymentErrorCode;
import com.rushcrew.payment_service.domain.model.Payment;
import com.rushcrew.payment_service.domain.model.PaymentTransaction;
import com.rushcrew.payment_service.domain.repository.PaymentRepository;
import com.rushcrew.payment_service.domain.repository.PaymentTransactionRepository;
import com.rushcrew.payment_service.domain.vo.Amount;
import com.rushcrew.payment_service.domain.vo.Cancel;
import com.rushcrew.payment_service.domain.vo.Card;
import com.rushcrew.payment_service.domain.vo.PaymentStatus;
import io.portone.sdk.server.payment.PaidPayment;
import io.portone.sdk.server.payment.PaymentMethodCard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 결제 상태를 DB에 기록한다.
 *
 * PortOne 호출은 PaymentService가 트랜잭션 밖에서 하고, 여기서는 DB 작업만 짧은 트랜잭션으로 처리한다.
 * 같은 주문의 결제 행을 모두 잠근 뒤 처리하므로 웹훅과 완료 요청이 동시에 와도 한 번만 반영된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentStateService {

    private final PaymentRepository paymentRepository;
    private final PaymentTransactionRepository paymentTransactionRepository;

    /**
     * 결제를 준비한다. 아직 끝나지 않은 같은 금액의 결제가 있으면 그대로 다시 쓴다.
     * (누를 때마다 새 결제를 만들면 한 주문이 두 번 결제될 수 있다)
     */
    @Transactional
    public PaymentPrepareResult prepare(UUID orderId, BigDecimal amount) {
        List<Payment> payments = paymentRepository.findAllByOrderIdForUpdate(orderId);
        if (payments.stream().anyMatch(p -> p.getStatus().isPaid())) {
            throw new BusinessException(PaymentErrorCode.ALREADY_PAID);
        }
        Payment payment = payments.stream()
                .filter(p -> p.getStatus().isPending() && p.getAmount().compareTo(amount) == 0)
                .findFirst()
                .orElseGet(() -> paymentRepository.save(
                        Payment.create(orderId, amount, UUID.randomUUID().toString())));
        return PaymentPrepareResult.of(payment.getPortonePaymentId(), payment);
    }

    /** PortOne에서 결제 완료로 확인된 건을 반영한다. 이미 반영됐으면 현재 상태만 돌려준다. */
    @Transactional
    public PaidOutcome recordPaid(String portOnePaymentId, PaidPayment paidPayment) {
        UUID orderId = paymentRepository.findOrderIdByPortonePaymentId(portOnePaymentId)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.INVALID_PAYMENT));
        List<Payment> payments = paymentRepository.findAllByOrderIdForUpdate(orderId);
        Payment payment = payments.stream()
                .filter(p -> portOnePaymentId.equals(p.getPortonePaymentId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.INVALID_PAYMENT));

        if (!payment.getStatus().isPending()) {
            return new PaidOutcome(PaymentResult.from(payment), false);
        }

        boolean paidByAnother = payments.stream()
                .anyMatch(p -> p != payment && p.getStatus().isPaid());
        if (paidByAnother) {
            return new PaidOutcome(PaymentResult.from(payment), true);
        }

        try {
            payment.verifyPaymentOrThrow(
                    paidPayment.getAmount().getPaid(), paidPayment.getCurrency().getValue());
        } catch (IllegalArgumentException e) {
            log.error("결제 검증 실패: paymentId={}, orderId={}, 이유={}",
                    payment.getPaymentId(), orderId, e.getMessage());
            throw new BusinessException(PaymentErrorCode.FAILED_VERIFYING_PAYMENT);
        }

        payment.completePayment();
        paymentRepository.save(payment);
        paymentTransactionRepository.save(toTransaction(payment, paidPayment));
        return new PaidOutcome(PaymentResult.from(payment), false);
    }

    /** 중복 결제를 PortOne에서 취소한 뒤 기록한다. 이 결제는 주문에 알리지 않는다. */
    @Transactional
    public PaymentResult recordDuplicateCancelled(UUID paymentId) {
        Payment payment = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.INVALID_PAYMENT));
        if (payment.getStatus().isPending()) {
            payment.completePayment();
            payment.cancelPayment();
            paymentRepository.save(payment);
        }
        return PaymentResult.from(payment);
    }

    @Transactional
    public PaymentResult recordCancelled(UUID paymentId, String reason) {
        Payment payment = paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.INVALID_PAYMENT));
        if (payment.getStatus().isPaid()) {
            payment.cancelPayment();
            paymentRepository.save(payment);
            paymentTransactionRepository.findFirstByPaymentOrderByRequestedAtDesc(payment)
                    .ifPresent(tx -> tx.addCancel(new Cancel(payment.getAmount(), reason)));
        }
        return PaymentResult.from(payment);
    }

    @Transactional(readOnly = true)
    public Payment getPayment(UUID paymentId) {
        return paymentRepository.findById(paymentId)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.INVALID_PAYMENT));
    }

    /** 주문의 대표 결제: 결제 완료된 건이 있으면 그 건, 없으면 가장 최근 건 */
    @Transactional(readOnly = true)
    public Payment getPaymentByOrderId(UUID orderId) {
        return paymentRepository.findByOrderId(orderId)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.INVALID_PAYMENT));
    }

    @Transactional(readOnly = true)
    public List<Payment> findUnsentCompleted(int limit) {
        return paymentRepository.findCompletedEventNotSent(PaymentStatus.PAID, limit);
    }

    @Transactional
    public void markCompletedEventSent(UUID paymentId) {
        paymentRepository.markCompletedEventSent(paymentId);
    }

    private PaymentTransaction toTransaction(Payment payment, PaidPayment paid) {
        PaymentTransaction transaction = PaymentTransaction.create(
                payment,
                paid.getTransactionId(),
                paid.getStoreId(),
                paid.getCurrency().getValue(),
                paid.getRequestedAt(),
                paid.getUpdatedAt(),
                paid.getStatusChangedAt()
        );
        transaction.addAmount(new Amount(
                paid.getAmount().getTotal(),
                paid.getAmount().getTaxFree(),
                paid.getAmount().getVat(),
                paid.getAmount().getSupply(),
                paid.getAmount().getDiscount(),
                paid.getAmount().getPaid()
        ));
        if (paid.getMethod() instanceof PaymentMethodCard method && method.getCard() != null) {
            var card = method.getCard();
            transaction.addCard(new Card(
                    card.getPublisher(),
                    card.getIssuer(),
                    Objects.toString(card.getBrand(), null),
                    Objects.toString(card.getType(), null),
                    Objects.toString(card.getOwnerType(), null),
                    card.getBin(),
                    card.getName(),
                    card.getNumber()
            ));
        }
        return transaction;
    }

    /** @param duplicate 같은 주문에 이미 완료된 다른 결제가 있어서 이 결제는 되돌려야 하는 경우 */
    public record PaidOutcome(PaymentResult result, boolean duplicate) {
    }
}
