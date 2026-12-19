package com.rushcrew.order_service.infrastructure.messaging.consumer;

import com.rushcrew.order_service.application.saga.dto.SagaFailureReason;
import java.util.UUID;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rushcrew.order_service.application.saga.handler.OrderSagaEventHandler;
import com.rushcrew.order_service.application.saga.service.SagaStateService;
import com.rushcrew.order_service.infrastructure.messaging.event.StockReservationFailedEvent;
import com.rushcrew.order_service.infrastructure.messaging.event.StockReservedEvent;
import com.rushcrew.order_service.infrastructure.messaging.event.StockRestoreFailedEvent;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class SagaEventConsumer {

	private final OrderSagaEventHandler handler;
	private final SagaStateService sagaStateService;
	private final ObjectMapper objectMapper;

	// 여기서 예외를 삼키면 메시지가 처리된 것으로 끝난다.
	// 그대로 던져 KafkaConfig의 에러 핸들러가 다시 시도하고, 계속 실패하면 DLT로 보내게 한다.

	@KafkaListener(topics = "stock.reserved", groupId = "order-saga")
	public void onStockReserved(String message) throws JsonProcessingException {
		StockReservedEvent event = objectMapper.readValue(message, StockReservedEvent.class);
		try {
			handler.handleStockReserved(event);
		} catch (Exception e) {
			log.error("[Saga-{}] 주문 생성 실패, 포인트와 재고를 되돌립니다.", event.sagaId(), e);
			sagaStateService.failAndCompensate(UUID.fromString(event.sagaId()), SagaFailureReason.of(e));
		}
	}

	@KafkaListener(topics = "stock.reservation.failed", groupId = "order-saga")
	public void onStockReservationFailed(String message) throws JsonProcessingException {
		StockReservationFailedEvent event = objectMapper.readValue(message, StockReservationFailedEvent.class);
		sagaStateService.failAndCompensate(UUID.fromString(event.sagaId()), event.reason());
	}

	@KafkaListener(topics = "stock.restore.failed", groupId = "order-saga")
	public void onStockRestoreFailed(String message) throws JsonProcessingException {
		handler.handleStockRestoreFailed(objectMapper.readValue(message, StockRestoreFailedEvent.class));
	}
}
