package com.rushcrew.payment_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rushcrew.common.dto.ApiResponse;
import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.payment_service.application.PaymentService;
import com.rushcrew.payment_service.application.command.PaymentCommand;
import com.rushcrew.payment_service.domain.model.Payment;
import com.rushcrew.payment_service.domain.vo.PaymentStatus;
import com.rushcrew.payment_service.infrastructure.client.OrderClient;
import com.rushcrew.payment_service.infrastructure.client.dto.OrderResponse;
import com.rushcrew.payment_service.infrastructure.event.PaymentEventProducer;
import com.rushcrew.payment_service.infrastructure.repository.PaymentJpaRepository;
import com.rushcrew.payment_service.infrastructure.repository.PaymentTransactionJpaRepository;
import io.portone.sdk.server.common.Currency;
import io.portone.sdk.server.payment.CancelPaymentResponse;
import io.portone.sdk.server.payment.PaidPayment;
import io.portone.sdk.server.payment.PaymentAmount;
import io.portone.sdk.server.payment.PaymentClient;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class PaymentFlowIntegrationTest extends IntegrationTestBase {

    private static final BigDecimal AMOUNT = new BigDecimal("30000");

    @Autowired PaymentService paymentService;
    @Autowired PaymentJpaRepository paymentRepository;
    @Autowired PaymentTransactionJpaRepository transactionRepository;

    @MockitoBean PaymentClient portone;
    @MockitoBean OrderClient orderClient;
    @MockitoBean PaymentEventProducer eventProducer;

    @AfterEach
    void clean() {
        transactionRepository.deleteAll();
        paymentRepository.deleteAll();
    }

    private UUID order(String status) {
        UUID orderId = UUID.randomUUID();
        when(orderClient.getOrder(orderId))
            .thenReturn(ApiResponse.success(new OrderResponse(orderId, AMOUNT, AMOUNT, status)));
        return orderId;
    }

    private String prepare(UUID orderId) {
        return paymentService.preparePayment(new PaymentCommand(orderId, AMOUNT)).portOnePaymentId();
    }

    private void paidAtPortOne(String portOnePaymentId, long paid) {
        PaymentAmount amount = mock(PaymentAmount.class);
        when(amount.getPaid()).thenReturn(paid);
        when(amount.getTotal()).thenReturn(paid);
        Currency currency = mock(Currency.class);
        when(currency.getValue()).thenReturn("KRW");
        PaidPayment payment = mock(PaidPayment.class);
        when(payment.getAmount()).thenReturn(amount);
        when(payment.getCurrency()).thenReturn(currency);
        when(payment.getTransactionId()).thenReturn("tx-1");
        when(payment.getStoreId()).thenReturn("store-1");
        when(payment.getRequestedAt()).thenReturn(Instant.now());
        when(portone.getPayment(portOnePaymentId)).thenReturn(CompletableFuture.completedFuture(payment));
    }

    private void cancelSucceedsAtPortOne() {
        when(portone.cancelPayment(anyString(), any(), any(), any(), anyString(), any(), any(), any()))
            .thenReturn(CompletableFuture.completedFuture(mock(CancelPaymentResponse.class)));
    }

    private Payment byPortOneId(String id) {
        return paymentRepository.findByPortonePaymentId(id).orElseThrow();
    }

    @Test
    @DisplayName("결제 버튼을 여러 번 눌러도 끝나지 않은 결제를 다시 쓴다")
    void prepare_reusesPendingPayment() {
        UUID orderId = order("PENDING");
        assertThat(prepare(orderId)).isEqualTo(prepare(orderId));
        assertThat(paymentRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("결제 대기 상태가 아닌 주문은 결제를 준비할 수 없다")
    void prepare_rejectsCancelledOrder() {
        UUID orderId = order("CANCELLED");
        assertThatThrownBy(() -> prepare(orderId)).isInstanceOf(BusinessException.class);
        assertThat(paymentRepository.count()).isZero();
    }

    @Test
    @DisplayName("결제 완료와 웹훅이 동시에 와도 결제·거래 기록은 한 건이고 값이 제자리에 저장된다")
    void complete_isIdempotentUnderConcurrency() throws Exception {
        String id = prepare(order("PENDING"));
        paidAtPortOne(id, 30000);

        try (var pool = Executors.newFixedThreadPool(5)) {
            Callable<Object> call = () -> paymentService.completePayment(id);
            for (var future : pool.invokeAll(List.of(call, call, call, call, call))) {
                future.get();
            }
        }

        assertThat(byPortOneId(id).getStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(byPortOneId(id).getCompletedEventSentAt()).isNotNull();
        assertThat(transactionRepository.findAll()).singleElement().satisfies(tx -> {
            assertThat(tx.getTransactionId()).isEqualTo("tx-1");
            assertThat(tx.getStoreId()).isEqualTo("store-1");
            assertThat(tx.getCurrency()).isEqualTo("KRW");
        });
    }

    @Test
    @DisplayName("실제 결제 금액이 다르면 완료로 바꾸지 않는다")
    void complete_rejectsDifferentAmount() {
        String id = prepare(order("PENDING"));
        paidAtPortOne(id, 100);
        assertThatThrownBy(() -> paymentService.completePayment(id)).isInstanceOf(BusinessException.class);
        assertThat(byPortOneId(id).getStatus()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    @DisplayName("이벤트 발행에 실패해도 결제는 저장되고 나중에 다시 보낸다")
    void complete_resendsFailedEvent() throws Exception {
        String id = prepare(order("PENDING"));
        paidAtPortOne(id, 30000);
        doThrow(new RuntimeException("kafka down")).when(eventProducer).publishPaymentCompleted(any());

        paymentService.completePayment(id);
        assertThat(byPortOneId(id).getStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(byPortOneId(id).getCompletedEventSentAt()).isNull();

        org.mockito.Mockito.doNothing().when(eventProducer).publishPaymentCompleted(any());
        paymentService.resendUnsentCompletedEvents();
        assertThat(byPortOneId(id).getCompletedEventSentAt()).isNotNull();
    }

    @Test
    @DisplayName("같은 주문이 두 번 결제되면 나중 결제는 PortOne에서 취소하고 주문에 알리지 않는다")
    void complete_cancelsDuplicatePayment() throws Exception {
        UUID orderId = order("PENDING");
        String first = prepare(orderId);
        Payment second = paymentRepository.save(Payment.create(orderId, AMOUNT, UUID.randomUUID().toString()));
        paidAtPortOne(first, 30000);
        paidAtPortOne(second.getPortonePaymentId(), 30000);
        cancelSucceedsAtPortOne();

        paymentService.completePayment(first);
        paymentService.completePayment(second.getPortonePaymentId());

        assertThat(byPortOneId(first).getStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(byPortOneId(second.getPortonePaymentId()).getStatus()).isEqualTo(PaymentStatus.CANCELLED);
        verify(portone).cancelPayment(
            eq(second.getPortonePaymentId()), any(), any(), any(), anyString(), any(), any(), any());
        verify(eventProducer, times(1)).publishPaymentCompleted(any());
    }

    @Test
    @DisplayName("주문 ID로 환불하면 PortOne 취소 후 상태를 바꾸고, 다시 불러도 성공한다")
    void cancelByOrder_isIdempotent() {
        UUID orderId = order("PENDING");
        String id = prepare(orderId);
        paidAtPortOne(id, 30000);
        paymentService.completePayment(id);
        cancelSucceedsAtPortOne();

        paymentService.cancelPaymentByOrderId(orderId, "환불");
        paymentService.cancelPaymentByOrderId(orderId, "환불");

        assertThat(byPortOneId(id).getStatus()).isEqualTo(PaymentStatus.CANCELLED);
        verify(portone, times(1))
            .cancelPayment(anyString(), any(), any(), any(), anyString(), any(), any(), any());
    }

    @Test
    @DisplayName("PortOne 취소가 실패하면 예외를 던지고 결제 상태를 그대로 둔다")
    void cancelByOrder_keepsPaidWhenPortOneFails() {
        UUID orderId = order("PENDING");
        String id = prepare(orderId);
        paidAtPortOne(id, 30000);
        paymentService.completePayment(id);
        when(portone.cancelPayment(anyString(), any(), any(), any(), anyString(), any(), any(), any()))
            .thenReturn(CompletableFuture.failedFuture(new RuntimeException("pg error")));

        assertThatThrownBy(() -> paymentService.cancelPaymentByOrderId(orderId, "환불"))
            .isInstanceOf(BusinessException.class);
        assertThat(byPortOneId(id).getStatus()).isEqualTo(PaymentStatus.PAID);
    }

    @Test
    @DisplayName("결제하지 않은 주문은 환불 요청이 실패한다")
    void cancelByOrder_rejectsUnpaid() {
        UUID orderId = order("PENDING");
        prepare(orderId);
        assertThatThrownBy(() -> paymentService.cancelPaymentByOrderId(orderId, "환불"))
            .isInstanceOf(BusinessException.class);
        verify(portone, never())
            .cancelPayment(anyString(), any(), any(), any(), anyString(), any(), any(), any());
    }
}
