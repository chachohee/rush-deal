package com.rushcrew.timedeal.infrastructure.kafka.dto;

import java.util.List;
import java.util.UUID;

/** 주문 결제가 끝나 예약 재고를 판매 재고로 바꿔 달라는 요청 */
public record StockConfirmEvent(
    UUID orderId,
    UUID sagaId,
    List<Item> items
) {
    public record Item(UUID stockId, Long quantity) {
    }
}
