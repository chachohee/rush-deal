package com.rushcrew.timedeal.presentation.dto.request;

import com.rushcrew.timedeal.application.command.CreateStockCommand;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record CreateStockRequest(
    @NotNull
    UUID productId,
    @NotNull
    @Min(1)
    Long totalStock
) {

    public CreateStockCommand toCommand() {
        return new CreateStockCommand(this.productId, this.totalStock);
    }
}
