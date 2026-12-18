package com.rushcrew.timedeal.infrastructure.kafka.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.timedeal.application.command.ConfirmStockCommand;
import com.rushcrew.timedeal.application.command.ReserveStockCommand;
import com.rushcrew.timedeal.application.command.RestoreStockCommand;
import com.rushcrew.timedeal.application.port.out.event.StockReservationFailedEvent;
import com.rushcrew.timedeal.application.port.out.event.StockRestoreFailedEvent;
import com.rushcrew.timedeal.application.service.StockService;
import com.rushcrew.timedeal.domain.vo.OrderId;
import com.rushcrew.timedeal.domain.vo.Quantity;
import com.rushcrew.timedeal.infrastructure.kafka.dto.StockConfirmEvent;
import com.rushcrew.timedeal.infrastructure.kafka.dto.StockReserveEvent;
import com.rushcrew.timedeal.infrastructure.kafka.dto.StockRestoreEvent;
import com.rushcrew.timedeal.infrastructure.kafka.publisher.StockEventProducer;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * 주문 서비스가 보내는 재고 요청을 처리한다.
 *
 * 재고 부족처럼 다시 해도 같은 실패(BusinessException)는 실패 이벤트로 알리고 끝낸다.
 * DB 장애 같은 나머지 예외는 그대로 던져 KafkaConsumerConfig의 에러 핸들러가 다시 시도하게 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StockEventConsumer {

    private final StockService stockService;
    private final ObjectMapper objectMapper;
    private final StockEventProducer stockEventProducer;

    @KafkaListener(topics = "stock.reservation.requested")
    public void reserve(String message) throws JsonProcessingException {
        StockReserveEvent event = objectMapper.readValue(message, StockReserveEvent.class);
        try {
            List<ReserveStockCommand> commands = event.orderItems().stream()
                .map(item -> new ReserveStockCommand(
                    OrderId.of(UUID.fromString(event.orderId())),
                    UUID.fromString(event.sagaId()),
                    UUID.fromString(item.timeDealStockId()),
                    Quantity.positive(item.quantity()),
                    event.userId()
                ))
                .toList();
            stockService.reserveStocksBatch(
                UUID.fromString(event.timeDealId()), UUID.fromString(event.productId()), commands);
        } catch (BusinessException e) {
            String reason = reasonOf(e);
            log.warn("[Saga-{}] 재고 예약 실패: {}", event.sagaId(), reason);
            stockEventProducer.publishStockReservationFailed(StockReservationFailedEvent.of(
                event.sagaId(),
                event.orderId(),
                event.orderItems().stream().map(StockReserveEvent.OrderItem::timeDealStockId).toList(),
                reason
            ));
        }
    }

    @KafkaListener(topics = "stock.confirm.requested")
    public void confirm(String message) throws JsonProcessingException {
        StockConfirmEvent event = objectMapper.readValue(message, StockConfirmEvent.class);
        stockService.confirmStocksBatch(event.items().stream()
            .map(item -> new ConfirmStockCommand(
                OrderId.of(event.orderId()), item.stockId(), Quantity.positive(item.quantity())))
            .toList());
    }

    @KafkaListener(topics = "stock.restore.requested")
    public void restoreBatch(String message) throws JsonProcessingException {
        StockRestoreEvent event = objectMapper.readValue(message, StockRestoreEvent.class);
        if (event.items() == null || event.items().isEmpty()) {
            log.warn("되돌릴 재고가 없는 요청: orderId={}", event.orderId());
            return;
        }
        try {
            stockService.restoreStocksBatch(event.items().stream()
                .map(item -> new RestoreStockCommand(
                    event.sagaId(),
                    item.stockId(),
                    Quantity.positive(item.quantity()),
                    OrderId.of(event.orderId()),
                    event.reason()
                ))
                .toList());
        } catch (BusinessException e) {
            String reason = reasonOf(e);
            log.error("[Saga-{}] 재고 복구 실패: {}", event.sagaId(), reason);
            stockEventProducer.publishStockRestoreFailed(StockRestoreFailedEvent.of(
                event.sagaId().toString(),
                event.orderId().toString(),
                event.items().stream().map(item -> item.stockId().toString()).toList(),
                reason
            ));
        }
    }

    private String reasonOf(BusinessException e) {
        return e.getErrorCode() != null ? e.getErrorCode().getMessage() : String.valueOf(e.getMessage());
    }
}
