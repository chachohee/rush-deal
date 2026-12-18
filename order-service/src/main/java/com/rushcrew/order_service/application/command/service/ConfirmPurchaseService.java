package com.rushcrew.order_service.application.command.service;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.application.command.dto.command.ConfirmPurchaseCommand;
import com.rushcrew.order_service.application.command.dto.result.ConfirmPurchaseResult;
import com.rushcrew.order_service.application.port.out.OrderCommandPort;
import com.rushcrew.order_service.application.command.usecase.ConfirmPurchaseUseCase;
import com.rushcrew.order_service.application.port.out.PointEventPort;
import com.rushcrew.order_service.domain.enums.OrderStatus;
import com.rushcrew.order_service.domain.model.order.Order;
import com.rushcrew.order_service.global.advice.OrderErrorCode;
import com.rushcrew.order_service.infrastructure.messaging.event.OutboxEventType;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ConfirmPurchaseService implements ConfirmPurchaseUseCase {

	private final OrderCommandPort orderCommandPort;
	private final PointEventPort pointEventPort;
	private final OrderEventRecorder orderEventRecorder;

	@Override
	@Transactional
	public ConfirmPurchaseResult confirmPurchase(ConfirmPurchaseCommand command) {
		log.info("구매확정 처리 시작: orderId={}, userId={}", command.orderId(), command.userId());

		Order order = orderCommandPort.findByIdForUpdate(command.orderId())
			.orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));

		if (!order.isOwnedBy(command.userId())) {
			throw new BusinessException(OrderErrorCode.ORDER_ACCESS_DENIED);
		}

		// 구매확정 가능 상태 검증
		if (!order.canConfirmPurchase()) {
			throw new BusinessException(OrderErrorCode.ORDER_CANNOT_CONFIRM_PURCHASE);
		}

		confirm(order, OrderStatus.PURCHASE_CONFIRMED.getDescription());

		return ConfirmPurchaseResult.builder()
			.orderId(order.getOrderId())
			.orderStatus(order.getStatus().name())
			.purchaseConfirmedAt(order.getPurchaseConfirmedAt())
			.build();
	}

	/** 자동 구매확정 배치용. 조회한 뒤 환불되는 등 상태가 바뀐 주문은 건너뛴다. */
	@Transactional
	public boolean confirmAutomatically(UUID orderId) {
		Order order = orderCommandPort.findByIdForUpdate(orderId)
			.orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));
		if (!order.canConfirmPurchase()) {
			return false;
		}
		confirm(order, "자동 구매확정");
		return true;
	}

	/** PAID → PURCHASE_CONFIRMED 로 바꾸고 포인트 적립을 요청한다. */
	private void confirm(Order order, String reason) {
		order.confirmPurchase(reason);
		orderCommandPort.save(order);

		pointEventPort.publishPointEarnRequested(
			order.getUserId(),
			order.getOrderId(),
			order.getFinalAmount(),
			order.getSagaId(),
			reason
		);

		Map<String, Object> details = new HashMap<>();
		details.put("finalAmount", order.getFinalAmount());
		details.put("purchaseConfirmedAt", order.getPurchaseConfirmedAt());
		orderEventRecorder.record(order, OutboxEventType.ORDER_PURCHASE_CONFIRMED, details);
		log.info("구매확정 완료: orderId={}, 사유={}", order.getOrderId(), reason);
	}
}
