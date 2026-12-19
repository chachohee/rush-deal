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

    @NotBlank(message = "제목을 입력해주세요.")
    String title,

    @NotBlank(message = "설명을 입력해주세요.")
    String description,

    @NotNull(message = "할인가를 입력해주세요.")
    @Positive(message = "할인가는 1원 이상이어야 합니다.")
    Long discountPrice,

    @Min(value = 1, message = "인당 구매 제한 수량은 1개 이상이어야 합니다.")
    Long limitQuantity,

    @NotNull(message = "시작 시간을 입력해주세요.")
    @Future(message = "시작 시간은 지금보다 뒤여야 합니다.")
    Instant startAt,

    @NotNull(message = "종료 시간을 입력해주세요.")
    @Future(message = "종료 시간은 지금보다 뒤여야 합니다.")
    Instant endAt,

    // 새 타임딜은 항상 SCHEDULED로 만든다. 예전 요청 형식과 맞추려고 받기만 하고 쓰지 않는다.
    TimeDealStatus status,

    @NotNull(message = "상품을 선택해주세요.")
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
