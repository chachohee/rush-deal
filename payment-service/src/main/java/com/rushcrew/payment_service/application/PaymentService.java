package com.rushcrew.payment_service.application;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.payment_service.application.command.PaymentCommand;
import com.rushcrew.payment_service.application.result.PaymentPrepareResult;
import com.rushcrew.payment_service.application.result.PaymentResult;
import com.rushcrew.payment_service.domain.exception.PaymentErrorCode;
import com.rushcrew.payment_service.domain.model.Payment;
import com.rushcrew.payment_service.infrastructure.client.OrderClient;
import com.rushcrew.payment_service.infrastructure.client.dto.OrderResponse;
import com.rushcrew.payment_service.infrastructure.event.PaymentCompletedEvent;
import com.rushcrew.payment_service.infrastructure.event.PaymentEventProducer;
import feign.FeignException;
import io.portone.sdk.server.errors.PaymentAlreadyCancelledException;
import io.portone.sdk.server.payment.PaidPayment;
import io.portone.sdk.server.payment.PaymentClient;
import io.portone.sdk.server.webhook.Webhook;
import io.portone.sdk.server.webhook.WebhookTransaction;
import io.portone.sdk.server.webhook.WebhookVerifier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final String CURRENCY = "KRW";
    private static final String PAYABLE_ORDER_STATUS = "PENDING";
    private static final long PORTONE_TIMEOUT_SECONDS = 20;

    private final PaymentStateService paymentStateService;
    private final PaymentClient portone;
    private final WebhookVerifier portoneWebhook;
    private final PaymentEventProducer paymentEventProducer;
    private final OrderClient orderClient;

    public PaymentPrepareResult preparePayment(PaymentCommand command) {
        OrderResponse order = getAccessibleOrder(command.orderId());
        if (!PAYABLE_ORDER_STATUS.equals(order.orderStatus())) {
            throw new BusinessException(PaymentErrorCode.ORDER_NOT_PAYABLE);
        }
        if (order.finalAmount() == null || order.finalAmount().signum() <= 0
                || order.finalAmount().compareTo(command.totalAmount()) != 0) {
            throw new BusinessException(PaymentErrorCode.AMOUNT_MISMATCH);
        }
        return paymentStateService.prepare(command.orderId(), command.totalAmount());
    }

    /** 결제창이 끝난 뒤 호출된다. 실제 결제 여부는 PortOne에 다시 물어본다. */
    public PaymentResult completePayment(String portOnePaymentId) {
        return syncPayment(portOnePaymentId);
    }

    public void handleWebhook(String body, String webhookId, String webhookTimestamp, String webhookSignature) {
        Webhook webhook;
        try {
            webhook = portoneWebhook.verify(body, webhookId, webhookSignature, webhookTimestamp);
        } catch (Exception e) {
            log.warn("웹훅 서명 검증 실패: webhookId={}", webhookId);
            throw new BusinessException(PaymentErrorCode.INVALID_WEBHOOK);
        }
        if (!(webhook instanceof WebhookTransaction transaction)) {
            return;
        }
        try {
            syncPayment(transaction.getData().getPaymentId());
        } catch (BusinessException e) {
            // 결제창 열림·실패 알림처럼 완료가 아닌 웹훅까지 오류로 답하면 PortOne이 계속 다시 보낸다.
            if (e.getErrorCode() != PaymentErrorCode.NOT_COMPLETED_PAYMENT
                    && e.getErrorCode() != PaymentErrorCode.INVALID_PAYMENT) {
                throw e;
            }
            log.info("처리할 내용이 없는 웹훅: webhookId={}, 이유={}", webhookId, e.getErrorCode().getName());
        }
    }

    private PaymentResult syncPayment(String portOnePaymentId) {
        var actualPayment = await(portone.getPayment(portOnePaymentId), PaymentErrorCode.FAILED_VERIFYING_PAYMENT);
        if (!(actualPayment instanceof PaidPayment paidPayment)) {
            throw new BusinessException(PaymentErrorCode.NOT_COMPLETED_PAYMENT);
        }

        PaymentStateService.PaidOutcome outcome = paymentStateService.recordPaid(portOnePaymentId, paidPayment);
        if (outcome.duplicate()) {
            String reason = "같은 주문의 중복 결제";
            log.warn("중복 결제를 취소합니다: paymentId={}, orderId={}",
                    outcome.result().paymentId(), outcome.result().orderId());
            cancelAtPortOne(portOnePaymentId, reason);
            return paymentStateService.recordDuplicateCancelled(outcome.result().paymentId());
        }

        publishCompletedIfNeeded(paymentStateService.getPayment(outcome.result().paymentId()));
        return outcome.result();
    }

    /** 관리자가 결제 ID로 취소 */
    public PaymentResult cancelPayment(UUID paymentId, String cancelReason) {
        return cancel(paymentStateService.getPayment(paymentId), cancelReason);
    }

    /** 주문 서비스가 환불할 때 호출한다. 이미 취소된 결제면 그대로 성공으로 답한다. */
    public PaymentResult cancelPaymentByOrderId(UUID orderId, String cancelReason) {
        return cancel(paymentStateService.getPaymentByOrderId(orderId), cancelReason);
    }

    private PaymentResult cancel(Payment payment, String cancelReason) {
        if (payment.getStatus().isPending()) {
            throw new BusinessException(PaymentErrorCode.NOT_COMPLETED_PAYMENT);
        }
        if (!payment.getStatus().isPaid()) {
            return PaymentResult.from(payment);
        }
        cancelAtPortOne(payment.getPortonePaymentId(), cancelReason);
        return paymentStateService.recordCancelled(payment.getPaymentId(), cancelReason);
    }

    private void cancelAtPortOne(String portOnePaymentId, String reason) {
        CompletableFuture<?> response = portone.cancelPayment(
                portOnePaymentId, null, null, null, reason, null, null, null);
        try {
            response.get(PORTONE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof PaymentAlreadyCancelledException) {
                return;
            }
            log.error("PortOne 결제 취소 실패: portOnePaymentId={}", portOnePaymentId, e.getCause());
            throw new BusinessException(PaymentErrorCode.FAILED_CANCEL_PAYMENT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(PaymentErrorCode.FAILED_CANCEL_PAYMENT);
        } catch (TimeoutException e) {
            log.error("PortOne 결제 취소 응답 시간 초과: portOnePaymentId={}", portOnePaymentId);
            throw new BusinessException(PaymentErrorCode.FAILED_CANCEL_PAYMENT);
        }
    }

    public PaymentResult findPaymentByPaymentId(UUID paymentId) {
        Payment payment = paymentStateService.getPayment(paymentId);
        getAccessibleOrder(payment.getOrderId());
        return PaymentResult.from(payment);
    }

    public PaymentResult findPaymentByOrderId(UUID orderId) {
        getAccessibleOrder(orderId);
        return PaymentResult.from(paymentStateService.getPaymentByOrderId(orderId));
    }

    /** Kafka 장애 등으로 보내지 못한 결제 완료 이벤트를 다시 보낸다. */
    public void resendUnsentCompletedEvents() {
        paymentStateService.findUnsentCompleted(100).forEach(this::publishCompletedIfNeeded);
    }

    private void publishCompletedIfNeeded(Payment payment) {
        if (!payment.getStatus().isPaid() || payment.getCompletedEventSentAt() != null) {
            return;
        }
        try {
            paymentEventProducer.publishPaymentCompleted(PaymentCompletedEvent.of(
                    payment.getPaymentId(), payment.getOrderId(), payment.getAmount(), CURRENCY));
            paymentStateService.markCompletedEventSent(payment.getPaymentId());
        } catch (Exception e) {
            // 결제 자체는 이미 저장됐다. 스케줄러가 다시 보낸다.
            log.error("결제 완료 이벤트 발행 실패, 나중에 다시 보냅니다: paymentId={}, orderId={}",
                    payment.getPaymentId(), payment.getOrderId(), e);
        }
    }

    /** 주문 서비스가 주문 소유자(또는 관리자)에게만 주문을 돌려주므로, 조회가 되면 권한이 있는 것이다. */
    private OrderResponse getAccessibleOrder(UUID orderId) {
        try {
            OrderResponse order = orderClient.getOrder(orderId).data();
            if (order == null) {
                throw new BusinessException(PaymentErrorCode.ORDER_NOT_FOUND);
            }
            return order;
        } catch (FeignException.FeignClientException e) {
            throw new BusinessException(PaymentErrorCode.ORDER_NOT_FOUND);
        } catch (FeignException e) {
            log.error("주문 조회 실패: orderId={}, status={}", orderId, e.status());
            throw new BusinessException(PaymentErrorCode.ORDER_SERVICE_ERROR);
        }
    }

    private <T> T await(CompletableFuture<T> future, PaymentErrorCode onFailure) {
        try {
            return future.get(PORTONE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(onFailure);
        } catch (ExecutionException | TimeoutException e) {
            log.error("PortOne 호출 실패", e);
            throw new BusinessException(onFailure);
        }
    }
}
