package com.rushcrew.order_service.application.query.service;

import java.util.UUID;

import org.springframework.stereotype.Service;

import com.rushcrew.order_service.application.query.dto.OrderSagaResult;
import com.rushcrew.order_service.application.port.out.SagaQueryPort;
import com.rushcrew.order_service.application.query.usecase.GetOrderSagaUseCase;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.global.advice.OrderErrorCode;
import com.rushcrew.order_service.global.advice.SagaErrorCode;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OrderSagaQueryService implements GetOrderSagaUseCase {

	private final SagaQueryPort sagaQueryPort;

	/** 주문을 넣은 본인과 관리자만 진행 상황을 볼 수 있다. */
	@Override
	public OrderSagaResult getSaga(UUID sagaId, Long userId, String role) {
		OrderSagaResult saga = sagaQueryPort.findBySagaId(sagaId)
			.orElseThrow(() -> new BusinessException(SagaErrorCode.SAGA_NOT_FOUND));

		if (!"MASTER".equals(role) && !saga.userId().equals(userId)) {
			throw new BusinessException(OrderErrorCode.ORDER_ACCESS_DENIED);
		}
		return saga;
	}
}
