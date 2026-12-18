package com.rushcrew.order_service.application.command.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.application.command.dto.command.RefundOrderCommand;
import com.rushcrew.order_service.application.command.dto.result.RefundOrderResult;
import com.rushcrew.order_service.application.port.out.OrderCommandPort;
import com.rushcrew.order_service.application.command.usecase.RefundOrderUseCase;
import com.rushcrew.order_service.application.port.out.PaymentPort;
import com.rushcrew.order_service.application.port.out.PointEventPort;
import com.rushcrew.order_service.application.port.out.StockEventPort;
import com.rushcrew.order_service.domain.enums.ReservationStatus;
import com.rushcrew.order_service.domain.model.order.Order;
import com.rushcrew.order_service.domain.model.order.OrderReservation;
import com.rushcrew.order_service.global.advice.OrderErrorCode;
import com.rushcrew.order_service.infrastructure.messaging.event.OutboxEventType;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class RefundOrderService implements RefundOrderUseCase {

	private final OrderCommandPort orderCommandPort;
	private final PaymentPort paymentPort;
	private final PointEventPort pointEventPort;
	private final StockEventPort stockEventPort;
	private final OrderEventRecorder orderEventRecorder;

	/**
	 * 주문 환불 처리
	 *
	 * 환불은 PAID 상태에서만 가능하다
	 * 구매확정(PURCHASE_CONFIRMED) 후에는 환불 불가능
	 *
	 * 처리 순서:
	 * 1. 주문 검증 (존재 여부, 소유자 확인)
	 * 2. 환불 가능 상태 검증 (PAID 상태만 가능)
	 * 3. 결제 취소 (Payment Service)
	 * 4. 주문 상태 변경 (PAID → REFUNDED)
	 * 5. 포인트 환불 이벤트 발행
	 * 6. 재고 복구 이벤트 발행
	 * 7. 주문 환불 이벤트 발행
	 */
	@Override
	@Transactional
	public RefundOrderResult refundOrder(RefundOrderCommand command) {
		log.info("환불 처리 시작: orderId={}, userId={}", command.orderId(), command.userId());

		Order order = orderCommandPort.findByIdForUpdate(command.orderId())
			.orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));

		if (!order.isOwnedBy(command.userId())) {
			throw new BusinessException(OrderErrorCode.ORDER_ACCESS_DENIED);
		}

		// 환불 가능 상태 검증: PAID 상태만 가능 (구매확정 후 환불 불가)
		if (!order.canRefund()) {
			throw new BusinessException(OrderErrorCode.ORDER_CANNOT_REFUND);
		}

		String reason = command.reason() != null && !command.reason().isBlank()
			? command.reason() : "사용자 요청에 의한 환불";

		// 결제 취소. 실패하면 예외가 나서 주문은 PAID로 남는다. 결제 서비스는 여러 번 호출해도 한 번만 취소한다.
		// 포인트로 전액을 낸 주문은 취소할 결제가 없다.
		if (order.getFinalAmount().signum() > 0) {
			paymentPort.cancelPayment(order.getOrderId(), reason);
		}

		// 주문 상태 변경: PAID → REFUNDED
		order.refund(reason);
		Order savedOrder = orderCommandPort.save(order);	// DB 저장

		log.info("주문 환불 완료: orderId={}, refundedAt={}",
			savedOrder.getOrderId(), savedOrder.getRefundedAt());

		// 재고를 되돌릴 예약 (RESERVED는 결제 확정 처리 전에 환불된 경우)
		List<OrderReservation> reservations = savedOrder.getReservations().stream()
			.filter(r -> r.getStatus() == ReservationStatus.CONFIRMED || r.getStatus() == ReservationStatus.RESERVED)
			.toList();
		reservations.forEach(OrderReservation::release);

		if (savedOrder.getPointUsed() != null && savedOrder.getPointUsed() > 0L) {
			pointEventPort.publishPointRefundRequested(
				savedOrder.getUserId(),
				savedOrder.getOrderId(),
				savedOrder.getSagaId(),
				savedOrder.getPointUsed(),
				"주문 환불에 의한 포인트 환불"
			);
		}

		if (!reservations.isEmpty()) {
			stockEventPort.publishStockReservationCancelledBatch(
				savedOrder.getOrderId(),
				savedOrder.getSagaId(),
				reservations.stream().collect(Collectors.toMap(
					OrderReservation::getTimeDealStockId, OrderReservation::getQuantity, Long::sum)),
				"주문 환불에 의한 재고 복구"
			);
		}

		Map<String, Object> details = new HashMap<>();
		details.put("refundAmount", savedOrder.getFinalAmount());
		details.put("refundedAt", savedOrder.getRefundedAt());
		orderEventRecorder.record(savedOrder, OutboxEventType.ORDER_REFUNDED, details);

		log.info("환불 처리 완료: orderId={}", savedOrder.getOrderId());

		return RefundOrderResult.builder()
			.orderId(savedOrder.getOrderId())
			.message("환불이 완료되었습니다.")
			.build();
	}
}
