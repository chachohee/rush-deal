package com.rushcrew.timedeal.application.port.out.event;

import java.time.Instant;
import java.util.List;

public record StockReservedEvent(
	String sagaId,
	String timeDealId,
	List<ReservedStockItem> reservedItems,
	Instant occurredAt
) {
	public static StockReservedEvent of(
		String sagaId,
		String timeDealId,
		List<ReservedStockItem> reservedItems
	) {
		return new StockReservedEvent(
			sagaId,
			timeDealId,
			reservedItems,
			Instant.now()
		);
	}

	public record ReservedStockItem(
		String timeDealStockId,
		String productId,
		String optionId,
		Long quantity,
		Long discountedPrice,
		Long originalPrice,
		String timeDealTitle,
		Long sellerId
	) {}
}
