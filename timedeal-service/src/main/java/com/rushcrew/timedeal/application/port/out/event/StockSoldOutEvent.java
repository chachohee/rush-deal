package com.rushcrew.timedeal.application.port.out.event;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 타임딜의 모든 옵션이 품절되었거나(SOLDOUT), 취소로 다시 살 수 있게 되었을 때(AVAILABLE)
 *
 * @param productId 대기열이 사용하는 실제 상품 ID (TimeDealProduct의 ID가 아니다)
 */
public record StockSoldOutEvent(
    UUID timeDealId,
    UUID productId,
    String status,
    LocalDateTime soldOutAt
) {
    public static final String SOLD_OUT = "SOLDOUT";
    public static final String AVAILABLE = "AVAILABLE";
}
