package com.rushcrew.order_service.application.command.service;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rushcrew.order_service.application.port.out.OrderCachePort;
import com.rushcrew.order_service.application.port.out.OutboxPort;
import com.rushcrew.order_service.domain.model.order.Order;

import lombok.RequiredArgsConstructor;

/**
 * 주문 상태가 바뀔 때 Outbox 이벤트를 남기고, 커밋된 뒤 오래된 캐시를 지운다.
 *
 * 저장에 실패하면 예외를 그대로 던져 주문 변경까지 함께 되돌린다.
 * 예외를 삼키면 상태만 바뀌고 다른 서비스는 모르는 주문이 생긴다.
 */
@Component
@RequiredArgsConstructor
public class OrderEventRecorder {

	private final OutboxPort outboxPort;
	private final OrderCachePort orderCachePort;
	private final ObjectMapper objectMapper;

	public void record(Order order, String eventType, Map<String, Object> details) {
		Map<String, Object> payload = new HashMap<>(details);
		payload.put("orderId", order.getOrderId());
		payload.put("userId", order.getUserId());
		payload.put("status", order.getStatus().name());

		try {
			outboxPort.createAndSave("ORDER", order.getOrderId(), eventType, objectMapper.writeValueAsString(payload));
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(eventType + " 이벤트를 JSON으로 바꾸지 못했습니다.", e);
		}
		evictCacheAfterCommit(order.getOrderId());
	}

	private void evictCacheAfterCommit(UUID orderId) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			orderCachePort.evictOrderCache(orderId);
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				orderCachePort.evictOrderCache(orderId);
			}
		});
	}
}
