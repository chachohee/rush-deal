package com.rushcrew.order_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rushcrew.order_service.global.advice.OrderErrorCode;
import com.rushcrew.common.dto.ApiResponse;
import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.application.command.dto.command.CancelOrderCommand;
import com.rushcrew.order_service.application.command.dto.command.CreateOrderCommand;
import com.rushcrew.order_service.application.command.dto.command.RefundOrderCommand;
import com.rushcrew.order_service.application.command.dto.command.RequestPaymentCommand;
import com.rushcrew.order_service.application.command.dto.result.RequestPaymentResult;
import com.rushcrew.order_service.application.command.service.CancelOrderService;
import com.rushcrew.order_service.application.command.service.CompletePaymentService;
import com.rushcrew.order_service.application.command.service.RefundOrderService;
import com.rushcrew.order_service.application.command.service.RequestPaymentService;
import com.rushcrew.order_service.application.query.service.OrderQueryService;
import com.rushcrew.order_service.application.query.service.OrderSagaQueryService;
import com.rushcrew.order_service.application.saga.orchestrator.OrderCreationSagaOrchestrator;
import com.rushcrew.order_service.application.saga.service.SagaRecoveryService;
import com.rushcrew.order_service.domain.enums.OrderStatus;
import com.rushcrew.order_service.domain.enums.ReservationStatus;
import com.rushcrew.order_service.domain.enums.SagaStatus;
import com.rushcrew.order_service.domain.model.order.Order;
import com.rushcrew.order_service.domain.model.order.OrderItem;
import com.rushcrew.order_service.domain.model.order.OrderReservation;
import com.rushcrew.order_service.domain.vo.ProductSnapshot;
import com.rushcrew.order_service.domain.vo.ShippingInfo;
import com.rushcrew.order_service.infrastructure.client.payment.dto.PaymentPrepareResponse;
import com.rushcrew.order_service.infrastructure.client.timedeal.dto.TimeDealResponse;
import com.rushcrew.order_service.infrastructure.persistence.order.OrderJpaRepository;
import com.rushcrew.order_service.infrastructure.persistence.outbox.entity.OutboxEventEntity;
import com.rushcrew.order_service.infrastructure.persistence.outbox.repository.OutboxEventJpaRepository;
import com.rushcrew.order_service.infrastructure.scheduler.PendingOrderTimeoutScheduler;
import feign.FeignException;
import feign.Request;
import feign.Response;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

/** 주문 접수부터 결제·취소·환불·구매확정까지를 실제 DB와 Kafka로 확인한다. 다른 서비스 호출만 흉내 낸다. */
class OrderFlowIntegrationTest extends IntegrationTestBase {

	private static final long USER = 7L;

	@Autowired OrderCreationSagaOrchestrator orchestrator;
	@Autowired OrderSagaQueryService sagaQueryService;
	@Autowired SagaRecoveryService sagaRecoveryService;
	@Autowired RequestPaymentService requestPaymentService;
	@Autowired CompletePaymentService completePaymentService;
	@Autowired CancelOrderService cancelOrderService;
	@Autowired RefundOrderService refundOrderService;
	@Autowired OrderQueryService orderQueryService;
	@Autowired PendingOrderTimeoutScheduler timeoutScheduler;
	@Autowired JobLauncher jobLauncher;
	@Autowired Job autoConfirmPurchaseJob;
	@Autowired OrderJpaRepository orderRepository;
	@Autowired OutboxEventJpaRepository outboxRepository;
	@Autowired KafkaTemplate<String, String> kafkaTemplate;
	@Autowired ObjectMapper objectMapper;
	@Autowired JdbcTemplate jdbc;

	@BeforeEach
	void clean() {
		jdbc.execute("""
			TRUNCATE order_schema.p_order, order_schema.p_order_item, order_schema.p_order_reservation,
			order_schema.p_order_history, order_schema.p_outbox_event,
			order_schema.p_saga_instance, order_schema.p_saga_step CASCADE""");
	}

	// ---------- 준비 ----------

	private Order order(long pointUsed, UUID timeDealId) {
		UUID stockId = UUID.randomUUID();
		ProductSnapshot snapshot = ProductSnapshot.builder()
			.timeDealStockId(stockId.toString()).productId(UUID.randomUUID().toString())
			.timeDealId(timeDealId.toString()).timeDealTitle("신발 타임딜").sellerId("1")
			.originalPrice(10000L).build();
		Order order = Order.create(
			UUID.randomUUID(), USER,
			List.of(OrderItem.create(stockId, 1L, 10000L, snapshot)),
			pointUsed,
			ShippingInfo.create("홍길동", "01012345678", "12345", "서울", "101호", null));
		order.assignSagaId(UUID.randomUUID());
		order.addReservation(OrderReservation.create(stockId, 1L));
		return orderRepository.save(order);
	}

	private Order order(long pointUsed) {
		return order(pointUsed, UUID.randomUUID());
	}

	private OrderStatus status(Order order) {
		return orderRepository.findById(order.getOrderId()).orElseThrow().getStatus();
	}

	private List<String> reservationStatuses(Order order) {
		return jdbc.queryForList(
			"SELECT status FROM order_schema.p_order_reservation WHERE order_id = ?", String.class, order.getOrderId());
	}

	private long events(UUID aggregateId, String type) {
		return outboxRepository.findByAggregateIdOrderByCreatedAtDesc(aggregateId).stream()
			.filter(e -> e.getEventType().equals(type)).count();
	}

	private FeignException feignError(int status, String body) {
		Request request = Request.create(
			Request.HttpMethod.POST, "/", Map.of(), new byte[0], StandardCharsets.UTF_8, null);
		return FeignException.errorStatus("test", Response.builder()
			.status(status).request(request).headers(Map.of())
			.body(body, StandardCharsets.UTF_8).build());
	}

	private CreateOrderCommand command(UUID timeDealId, UUID stockId, long quantity, long point) {
		return new CreateOrderCommand(
			USER, timeDealId, UUID.randomUUID(), "token", "USER",
			List.of(new CreateOrderCommand.OrderItemCommand(stockId, quantity)), point,
			new CreateOrderCommand.ShippingInfoCommand("홍길동", "01012345678", "12345", "서울", "101호", null));
	}

	private void openTimeDeal(UUID timeDealId, Long limit) {
		when(queueClient.validateToken(anyString(), anyString(), any(), anyString()))
			.thenReturn(ApiResponse.success(true));
		when(timeDealClient.getTimeDeal(timeDealId.toString())).thenReturn(new TimeDealResponse(
			timeDealId.toString(), "신발 타임딜", "IN_PROGRESS", 10000L, limit));
	}

	private SagaStatus sagaStatus(UUID sagaId) {
		return sagaQueryService.getSaga(sagaId, USER, "USER").status();
	}

	private String sagaError(UUID sagaId) {
		return sagaQueryService.getSaga(sagaId, USER, "USER").errorMessage();
	}

	private String reservedMessage(UUID sagaId, UUID timeDealId, UUID stockId, long quantity) throws Exception {
		return objectMapper.writeValueAsString(Map.of(
			"sagaId", sagaId.toString(),
			"timeDealId", timeDealId.toString(),
			"reservedItems", List.of(Map.of(
				"timeDealStockId", stockId.toString(), "productId", UUID.randomUUID().toString(),
				"optionId", UUID.randomUUID().toString(), "quantity", quantity,
				"discountedPrice", 10000, "originalPrice", 10000,
				"timeDealTitle", "신발 타임딜", "sellerId", 1)),
			"occurredAt", Instant.now().toString()));
	}

	// ---------- 결제 ----------

	@Test
	@DisplayName("결제를 준비하기만 해서는 주문이 결제 완료로 바뀌지 않는다")
	void requestPayment_keepsPending() {
		Order order = order(0);
		when(paymentClient.requestPayment(any())).thenReturn(
			new PaymentPrepareResponse(UUID.randomUUID(), "portone-1", 10000L, "결제요청"));

		RequestPaymentResult result = requestPaymentService.requestPayment(
			RequestPaymentCommand.of(order.getOrderId(), USER));

		assertThat(result.portOnePaymentId()).isEqualTo("portone-1");
		assertThat(status(order)).isEqualTo(OrderStatus.PENDING);
	}

	@Test
	@DisplayName("포인트로 전액을 낸 주문은 결제창 없이 바로 결제 완료된다")
	void requestPayment_completesFreeOrder() {
		Order order = order(10000);
		RequestPaymentResult result = requestPaymentService.requestPayment(
			RequestPaymentCommand.of(order.getOrderId(), USER));

		assertThat(result.orderStatus()).isEqualTo("PAID");
		assertThat(status(order)).isEqualTo(OrderStatus.PAID);
		verify(paymentClient, never()).requestPayment(any());
	}

	@Test
	@DisplayName("payment.completed 이벤트가 여러 번 와도 주문은 한 번만 결제 완료되고 재고 확정을 요청한다")
	void paymentCompleted_marksOrderPaidOnce() {
		Order order = order(0);
		// 캐시에 결제 전 상태를 넣어 둔다
		assertThat(orderQueryService.getOrderDetail(order.getOrderId(), USER, "USER").getOrderStatus())
			.isEqualTo("PENDING");

		String message = "{\"orderId\":\"" + order.getOrderId() + "\",\"completedAt\":[2026,1,1,0,0]}";
		kafkaTemplate.send("payment.completed", order.getOrderId().toString(), message);
		kafkaTemplate.send("payment.completed", order.getOrderId().toString(), message);

		Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
			assertThat(orderQueryService.getOrderDetail(order.getOrderId(), USER, "USER").getOrderStatus())
				.isEqualTo("PAID"));
		assertThat(completePaymentService.completePayment(order.getOrderId())).isTrue();

		assertThat(reservationStatuses(order)).containsExactly(ReservationStatus.CONFIRMED.name());
		assertThat(events(order.getOrderId(), "ORDER_PAID")).isEqualTo(1);
		assertThat(events(order.getOrderId(), "STOCK_CONFIRM_REQUESTED")).isEqualTo(1);
	}

	@Test
	@DisplayName("이미 취소된 주문이 결제되면 결제를 되돌린다")
	void paymentCompleted_refundsCancelledOrder() {
		Order order = order(0);
		cancelOrderService.cancelOrder(CancelOrderCommand.ofUser(order.getOrderId(), USER, "변심"));

		kafkaTemplate.send("payment.completed", "{\"orderId\":\"" + order.getOrderId() + "\"}");

		verify(paymentClient, timeout(30_000)).cancelPayment(eq(order.getOrderId()), any());
		assertThat(status(order)).isEqualTo(OrderStatus.CANCELLED);
	}

	@Test
	@DisplayName("취소와 결제 완료가 동시에 와도 둘 중 하나만 적용된다")
	void cancelAndPay_areSerialized() throws Exception {
		for (int i = 0; i < 10; i++) {
			Order order = order(0);
			boolean cancelled;
			boolean paid;
			try (var pool = Executors.newFixedThreadPool(2)) {
				Callable<Boolean> cancel = () -> {
					try {
						cancelOrderService.cancelOrder(CancelOrderCommand.ofUser(order.getOrderId(), USER, "변심"));
						return true;
					} catch (BusinessException e) {
						return false;
					}
				};
				Callable<Boolean> pay = () -> completePaymentService.completePayment(order.getOrderId());
				var results = pool.invokeAll(List.of(cancel, pay));
				cancelled = results.get(0).get();
				paid = results.get(1).get();
			}
			assertThat(cancelled).isNotEqualTo(paid);
			assertThat(status(order)).isEqualTo(paid ? OrderStatus.PAID : OrderStatus.CANCELLED);
		}
	}

	// ---------- 환불·취소 ----------

	@Test
	@DisplayName("결제 취소가 실패하면 주문을 환불로 바꾸지 않는다")
	void refund_keepsPaidWhenPaymentCancelFails() {
		Order order = order(1000);
		completePaymentService.completePayment(order.getOrderId());
		doThrow(feignError(502, "pg error")).when(paymentClient).cancelPayment(any(), any());

		assertThatThrownBy(() -> refundOrderService.refundOrder(
			RefundOrderCommand.of(order.getOrderId(), USER, null))).isInstanceOf(BusinessException.class);

		assertThat(status(order)).isEqualTo(OrderStatus.PAID);
		assertThat(events(order.getOrderId(), "POINT_REFUND_REQUESTED")).isZero();
	}

	@Test
	@DisplayName("환불하면 결제를 취소하고 포인트와 재고를 되돌리도록 요청한다")
	void refund_restoresEverything() {
		Order order = order(1000);
		completePaymentService.completePayment(order.getOrderId());

		refundOrderService.refundOrder(RefundOrderCommand.of(order.getOrderId(), USER, null));

		verify(paymentClient).cancelPayment(eq(order.getOrderId()), any());
		assertThat(status(order)).isEqualTo(OrderStatus.REFUNDED);
		assertThat(reservationStatuses(order)).containsExactly(ReservationStatus.CANCELLED.name());
		assertThat(events(order.getOrderId(), "POINT_REFUND_REQUESTED")).isEqualTo(1);
		assertThat(events(order.getOrderId(), "STOCK_ROLLBACK_REQUESTED")).isEqualTo(1);
		assertThat(events(order.getOrderId(), "ORDER_REFUNDED")).isEqualTo(1);
	}

	@Test
	@DisplayName("시간이 지난 결제 대기 주문은 한 번 실행에 빠짐없이 취소한다")
	void timeout_cancelsEveryOrder() {
		for (int i = 0; i < 205; i++) {
			order(0);
		}
		Order recent = order(0);
		jdbc.update("UPDATE order_schema.p_order SET ordered_at = now() - interval '16 minutes' WHERE order_id <> ?",
			recent.getOrderId());

		timeoutScheduler.cancelTimedOutPendingOrders();

		assertThat(jdbc.queryForObject(
			"SELECT count(*) FROM order_schema.p_order WHERE status = 'CANCELLED'", Long.class)).isEqualTo(205);
		assertThat(status(recent)).isEqualTo(OrderStatus.PENDING);
	}

	@Test
	@DisplayName("자동 구매확정 배치는 실행할 때마다 대상을 새로 찾고, 포인트 적립과 이벤트를 남긴다")
	void autoConfirm_findsTargetsOnEachRun() throws Exception {
		Order first = order(0);
		Order second = order(0);
		for (Order order : List.of(first, second)) {
			completePaymentService.completePayment(order.getOrderId());
			runAutoConfirm();
			assertThat(status(order)).isEqualTo(OrderStatus.PAID); // 아직 7일이 지나지 않음

			jdbc.update("UPDATE order_schema.p_order SET auto_confirm_scheduled_at = now() - interval '1 second' "
				+ "WHERE order_id = ?", order.getOrderId());
			runAutoConfirm();
			assertThat(status(order)).isEqualTo(OrderStatus.PURCHASE_CONFIRMED);
			assertThat(events(order.getOrderId(), "POINT_EARN_REQUESTED")).isEqualTo(1);
			assertThat(events(order.getOrderId(), "ORDER_PURCHASE_CONFIRMED")).isEqualTo(1);
		}
	}

	private void runAutoConfirm() throws Exception {
		var execution = jobLauncher.run(autoConfirmPurchaseJob,
			new JobParametersBuilder().addString("run", UUID.randomUUID().toString()).toJobParameters());
		assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
	}

	// ---------- 주문 생성 Saga ----------

	@Test
	@DisplayName("재고 예약 이벤트가 오면 주문이 만들어지고 본인만 진행 상황을 볼 수 있다")
	void saga_createsOrder() throws Exception {
		UUID timeDealId = UUID.randomUUID();
		UUID stockId = UUID.randomUUID();
		openTimeDeal(timeDealId, 2L);

		UUID sagaId = orchestrator.execute(command(timeDealId, stockId, 1, 500));
		kafkaTemplate.send("stock.reserved", reservedMessage(sagaId, timeDealId, stockId, 1));

		Awaitility.await().atMost(Duration.ofSeconds(30))
			.untilAsserted(() -> assertThat(sagaStatus(sagaId)).isEqualTo(SagaStatus.COMPLETED));
		UUID orderId = sagaQueryService.getSaga(sagaId, USER, "USER").orderId();
		var detail = orderQueryService.getOrderDetail(orderId, USER, "USER");
		assertThat(detail.getFinalAmount()).isEqualTo(9500L);
		assertThat(detail.getOrderItems().get(0).productName()).isEqualTo("신발 타임딜");
		assertThatThrownBy(() -> sagaQueryService.getSaga(sagaId, 999L, "USER"))
			.isInstanceOf(BusinessException.class);
	}

	@Test
	@DisplayName("포인트 서비스 응답을 확인하지 못하면 포인트 되돌리기 이벤트가 롤백되지 않고 남는다")
	void saga_compensatesUnknownPointResult() {
		UUID timeDealId = UUID.randomUUID();
		openTimeDeal(timeDealId, null);
		doThrow(feignError(500, "")).when(pointClient).usePoint(any());

		assertThatThrownBy(() -> orchestrator.execute(command(timeDealId, UUID.randomUUID(), 1, 500)))
			.isInstanceOf(BusinessException.class);

		assertThat(jdbc.queryForObject("SELECT status FROM order_schema.p_saga_instance", String.class))
			.isEqualTo("FAILED");
		assertThat(outboxRepository.findAll()).extracting(OutboxEventEntity::getEventType)
			.containsExactly("POINT_USE_CANCEL_REQUESTED");
	}

	@Test
	@DisplayName("포인트 잔액 부족은 그 이유로 알려준다")
	void saga_reportsNotEnoughPoints() {
		UUID timeDealId = UUID.randomUUID();
		openTimeDeal(timeDealId, null);
		doThrow(feignError(400, "{\"code\":\"POINT-002\"}")).when(pointClient).usePoint(any());

		assertThatThrownBy(() -> orchestrator.execute(command(timeDealId, UUID.randomUUID(), 1, 500)))
			.isInstanceOfSatisfying(BusinessException.class,
				e -> assertThat(e.getErrorCode().getName()).isEqualTo("NOT_ENOUGH_POINTS"));
	}

	@Test
	@DisplayName("동시에 접수된 주문도 1인당 구매 제한을 넘기면 하나만 만들어지고 나머지는 되돌린다")
	void saga_enforcesLimitAcrossParallelOrders() throws Exception {
		UUID timeDealId = UUID.randomUUID();
		UUID stockId = UUID.randomUUID();
		openTimeDeal(timeDealId, 1L);

		// 둘 다 아직 주문이 없는 시점에 접수되어 접수 검증은 통과한다
		UUID first = orchestrator.execute(command(timeDealId, stockId, 1, 500));
		UUID second = orchestrator.execute(command(timeDealId, stockId, 1, 500));
		kafkaTemplate.send("stock.reserved", reservedMessage(first, timeDealId, stockId, 1));
		kafkaTemplate.send("stock.reserved", reservedMessage(second, timeDealId, stockId, 1));

		Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
			assertThat(List.of(sagaStatus(first), sagaStatus(second)))
				.containsExactlyInAnyOrder(SagaStatus.COMPLETED, SagaStatus.FAILED));
		assertThat(orderRepository.count()).isEqualTo(1);
		assertThat(outboxRepository.findAll()).extracting(OutboxEventEntity::getEventType)
			.contains("STOCK_ROLLBACK_REQUESTED", "POINT_USE_CANCEL_REQUESTED");
		UUID failed = sagaStatus(first) == SagaStatus.FAILED ? first : second;
		assertThat(sagaError(failed)).isEqualTo(OrderErrorCode.PURCHASE_LIMIT_EXCEEDED.getMessage());
	}

	@Test
	@DisplayName("타임딜 서비스 오류는 '이미 존재합니다'가 아니라 주문 처리 실패로 알려준다")
	void saga_reportsProcessingFailureOnServerError() {
		UUID timeDealId = UUID.randomUUID();
		openTimeDeal(timeDealId, null);
		doThrow(feignError(500, "")).when(timeDealClient).getTimeDeal(any());

		assertThatThrownBy(() -> orchestrator.execute(command(timeDealId, UUID.randomUUID(), 1, 0)))
			.isInstanceOfSatisfying(BusinessException.class,
				e -> assertThat(e.getErrorCode()).isEqualTo(OrderErrorCode.ORDER_PROCESSING_FAILED));
		assertThat(jdbc.queryForObject("SELECT error_message FROM order_schema.p_saga_instance", String.class))
			.isEqualTo(OrderErrorCode.ORDER_PROCESSING_FAILED.getMessage());
	}

	@Test
	@DisplayName("재고 예약 실패 이유는 받은 문구 그대로 보여준다")
	void saga_keepsStockFailureReason() throws Exception {
		UUID timeDealId = UUID.randomUUID();
		UUID stockId = UUID.randomUUID();
		openTimeDeal(timeDealId, null);
		UUID sagaId = orchestrator.execute(command(timeDealId, stockId, 1, 0));

		kafkaTemplate.send("stock.reservation.failed", objectMapper.writeValueAsString(Map.of(
			"sagaId", sagaId.toString(), "orderId", UUID.randomUUID().toString(),
			"stockIds", List.of(stockId.toString()), "reason", "재고가 부족합니다.")));

		Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
			assertThat(sagaError(sagaId)).isEqualTo("재고가 부족합니다."));
	}

	@Test
	@DisplayName("응답이 없는 Saga는 되돌리고, 그 뒤에 늦게 온 재고 예약도 되돌린다")
	void saga_recoversTimedOutAndLateReservation() throws Exception {
		UUID timeDealId = UUID.randomUUID();
		UUID stockId = UUID.randomUUID();
		openTimeDeal(timeDealId, null);
		UUID sagaId = orchestrator.execute(command(timeDealId, stockId, 1, 500));
		jdbc.update("UPDATE order_schema.p_saga_instance SET created_at = now() - interval '11 minutes'");

		sagaRecoveryService.recoverTimedOutSagas(Duration.ofMinutes(10));
		assertThat(sagaStatus(sagaId)).isEqualTo(SagaStatus.FAILED);
		assertThat(sagaError(sagaId)).isEqualTo(OrderErrorCode.ORDER_PROCESSING_TIMEOUT.getMessage());
		assertThat(outboxRepository.findAll()).extracting(OutboxEventEntity::getEventType)
			.contains("STOCK_ROLLBACK_REQUESTED", "POINT_USE_CANCEL_REQUESTED");

		kafkaTemplate.send("stock.reserved", reservedMessage(sagaId, timeDealId, stockId, 1));
		Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
			assertThat(outboxRepository.findAll()).extracting(OutboxEventEntity::getEventType)
				.filteredOn("STOCK_ROLLBACK_REQUESTED"::equals).hasSize(2));
		assertThat(orderRepository.count()).isZero();
	}
}
