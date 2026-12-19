package com.rushcrew.order_service.infrastructure.messaging.event;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderCreatedEvent(
	UUID orderId,
	Long userId,
	String status,
	Long totalAmount,
	Long pointUsed,
	Long finalAmount,
	Instant orderedAt,
	List<OrderItemDto> items  // 추가!
) {
	public record OrderItemDto(
		UUID timeDealStockId,
		Integer quantity,
		Long unitPrice,
		Long discountPrice
	) {}
}
