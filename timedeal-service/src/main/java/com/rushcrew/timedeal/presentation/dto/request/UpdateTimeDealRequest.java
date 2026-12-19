package com.rushcrew.timedeal.presentation.dto.request;

import com.rushcrew.timedeal.application.command.UpdateTimeDealCommand;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Positive;
import java.time.Instant;

public record UpdateTimeDealRequest(
    String title,
    String description,

    @Positive(message = "할인가는 1원 이상이어야 합니다.")
    Long discountPrice,

    @Positive(message = "인당 구매 제한 수량은 1개 이상이어야 합니다.")
    Long limitQuantity,

    @Future(message = "시작 시간은 지금보다 뒤여야 합니다.")
    Instant startAt,

    @Future(message = "종료 시간은 지금보다 뒤여야 합니다.")
    Instant endAt
) {

    public UpdateTimeDealCommand toCommand() {
        return new UpdateTimeDealCommand(
            this.title,
            this.description,
            this.discountPrice,
            this.limitQuantity,
            this.startAt,
            this.endAt
        );
    }
}
