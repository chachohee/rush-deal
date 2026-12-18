package com.rushcrew.timedeal.application.result;

import com.rushcrew.timedeal.domain.entity.TimeDealProduct;
import com.rushcrew.timedeal.domain.entity.TimeDealStock;
import com.rushcrew.timedeal.domain.vo.TimeDealProductStatus;
import java.util.UUID;

/**
 * @param id             타임딜 상품 ID (재고를 등록할 때 사용)
 * @param stockId        재고 ID (주문할 때 사용). 아직 재고를 등록하지 않았으면 null
 * @param availableStock 지금 살 수 있는 수량
 */
public record TimeDealProductResult(
    UUID id,
    UUID stockId,
    UUID productId,
    UUID productOptionId,
    Long availableStock,
    TimeDealProductStatus timeDealProductStatus
) {

    public static TimeDealProductResult of(TimeDealProduct product, TimeDealStock stock) {
        return new TimeDealProductResult(
            product.getId(),
            stock != null ? stock.getId() : null,
            product.getItemIds().getProductId(),
            product.getItemIds().getOptionId(),
            stock != null ? stock.getStockCounts().getAvailable() : 0L,
            product.getStatus()
        );
    }
}
