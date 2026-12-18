package com.rushcrew.order_service.application.command.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.application.port.out.OrderCommandPort;
import com.rushcrew.order_service.application.port.out.StockEventPort;
import com.rushcrew.order_service.domain.enums.OrderStatus;
import com.rushcrew.order_service.domain.enums.ReservationStatus;
import com.rushcrew.order_service.domain.model.order.Order;
import com.rushcrew.order_service.domain.model.order.OrderReservation;
import com.rushcrew.order_service.global.advice.OrderErrorCode;
import com.rushcrew.order_service.infrastructure.messaging.event.OutboxEventType;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 실제 결제가 끝난 주문을 PAID로 바꾼다. 같은 요청이 여러 번 와도 한 번만 반영한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class CompletePaymentService {

	private final OrderCommandPort orderCommandPort;
	private final StockEventPort stockEventPort;
	private final OrderEventRecorder orderEventRecorder;

	/**
	 * @return 주문이 결제된 상태면 true. 이미 취소·환불된 주문이라 받은 돈을 돌려줘야 하면 false
	 */
	@Transactional
	public boolean completePayment(UUID orderId) {
		Order order = orderCommandPort.findByIdForUpdate(orderId)
			.orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));

		if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.REFUNDED) {
			return false;
		}
		if (!order.canPay()) {
			log.info("이미 결제 처리된 주문: orderId={}, status={}", orderId, order.getStatus());
			return true;
		}

		order.completePayment();

		List<OrderReservation> reserved = order.getReservations().stream()
			.filter(r -> r.getStatus() == ReservationStatus.RESERVED)
			.toList();
		reserved.forEach(OrderReservation::confirm);
		orderCommandPort.save(order);

		if (!reserved.isEmpty()) {
			stockEventPort.publishStockConfirmRequested(
				orderId,
				order.getSagaId(),
				reserved.stream().collect(Collectors.toMap(
					OrderReservation::getTimeDealStockId, OrderReservation::getQuantity, Long::sum))
			);
		}

		Map<String, Object> details = new HashMap<>();
		details.put("paymentAmount", order.getFinalAmount());
		details.put("paymentCompletedAt", order.getPaymentCompletedAt());
		details.put("autoConfirmScheduledAt", order.getAutoConfirmScheduledAt());
		orderEventRecorder.record(order, OutboxEventType.ORDER_PAID, details);

		log.info("주문 결제 완료: orderId={}", orderId);
		return true;
	}
}
