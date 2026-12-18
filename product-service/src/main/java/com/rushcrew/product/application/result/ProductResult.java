package com.rushcrew.product.application.result;

import com.rushcrew.product.domain.vo.Category;
import com.rushcrew.product.domain.entity.Product;
import java.util.UUID;

public record ProductResult(
    UUID productId,
    String companyName,
    String productName,
    String description,
    Long price,
    String imageUrl,
    Category category,
    Boolean isActive
) {

    public static ProductResult from(Product product) {
        return new ProductResult(
            product.getId(),
            product.getCompanyName(),
            product.getProductInfo().getName(),
            product.getProductInfo().getDescription(),
            product.getPrice().getAmount(),
            product.getImageUrl(),
            product.getCategory(),
            product.getIsActive()
        );
    }
}
