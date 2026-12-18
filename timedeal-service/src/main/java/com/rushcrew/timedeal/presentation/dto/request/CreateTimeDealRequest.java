package com.rushcrew.timedeal.presentation.dto.request;

import com.rushcrew.timedeal.application.command.CreateTimeDealCommand;
import com.rushcrew.timedeal.domain.vo.LimitQuantity;
import com.rushcrew.timedeal.domain.vo.Period;
import com.rushcrew.timedeal.domain.vo.Price;
import com.rushcrew.timedeal.domain.vo.TimeDealStatus;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.UUID;

public record CreateTimeDealRequest(

    @NotBlank
    String title,

    @NotBlank
    String description,

    @NotNull
    @Positive
    Long discountPrice,

    @Min(value = 1, message = "인당 구매 제한 수량은 0 또는 음수일 수 없습니다.")
    Long limitQuantity,

    @NotNull
    @Future(message = "이후의 시간만 입력 가능합니다.")
    Instant startAt,

    @NotNull
    @Future(message = "이후의 시간만 입력 가능합니다.")
    Instant endAt,

    // 새 타임딜은 항상 SCHEDULED로 만든다. 예전 요청 형식과 맞추려고 받기만 하고 쓰지 않는다.
    TimeDealStatus status,

    @NotNull(message = "타임딜에서 판매할 상품ID는 필수입니다.")
    UUID productId
) {

    public CreateTimeDealCommand toCommand() {
        return new CreateTimeDealCommand(
            this.title,
            this.description,
            Price.of(this.discountPrice),
            LimitQuantity.of(this.limitQuantity),
            Period.of(this.startAt, this.endAt),
            this.status,
            this.productId
        );
    }
}
