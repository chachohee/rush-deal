package com.rushcrew.timedeal.presentation.dto.request;

import com.rushcrew.timedeal.application.command.CreateStockCommand;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record CreateStockRequest(
    @NotNull(message = "상품을 선택해주세요.")
    UUID productId,
    @NotNull(message = "재고 수량을 입력해주세요.")
    @Min(value = 1, message = "재고 수량은 1개 이상이어야 합니다.")
    Long totalStock
) {

    public CreateStockCommand toCommand() {
        return new CreateStockCommand(this.productId, this.totalStock);
    }
}
