package com.rushcrew.order_service.infrastructure.messaging.publisher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rushcrew.order_service.application.port.out.StockEventPort;
import com.rushcrew.order_service.domain.model.order.OrderReservation;
import com.rushcrew.order_service.infrastructure.messaging.event.OutboxEventType;
import com.rushcrew.order_service.infrastructure.persistence.outbox.entity.OutboxEventEntity;
import com.rushcrew.order_service.infrastructure.persistence.outbox.repository.OutboxEventJpaRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class StockEventPublisher implements StockEventPort {

	private final OutboxEventJpaRepository outboxRepository;
	private final ObjectMapper objectMapper;

	@Override
	public void publishStockConfirmRequested(UUID orderId, UUID sagaId, Map<UUID, Long> stocks) {
		save(OutboxEventType.STOCK_CONFIRM_REQUESTED, orderId, sagaId, stocks, "결제 완료");
	}

	@Override
	public void publishStockReservationCancelledBatch(UUID orderId, UUID sagaId, Map<UUID, Long> stockReservations, String reason) {
		save(OutboxEventType.STOCK_ROLLBACK_REQUESTED, orderId, sagaId, stockReservations, reason);
	}

	private void save(String eventType, UUID orderId, UUID sagaId, Map<UUID, Long> stocks, String reason) {
		List<Map<String, Object>> items = stocks.entrySet().stream()
			.map(entry -> Map.<String, Object>of(
				"stockId", entry.getKey().toString(),
				"quantity", entry.getValue()))
			.toList();

		Map<String, Object> event = new HashMap<>();
		event.put("orderId", orderId.toString());
		event.put("sagaId", sagaId.toString());
		event.put("reason", reason);
		event.put("items", items);

		try {
			outboxRepository.save(OutboxEventEntity.create(
				"ORDER", orderId, eventType, objectMapper.writeValueAsString(event)));
		} catch (JsonProcessingException e) {
			throw new IllegalStateException("재고 이벤트를 JSON으로 바꾸지 못했습니다.", e);
		}
		log.info("재고 이벤트 Outbox 저장: eventType={}, orderId={}, itemCount={}", eventType, orderId, items.size());
	}
}
