package com.rushcrew.payment_service.domain.vo;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Cancel {

    private Long cancelAmount;

    private String cancelReason;

    private Instant cancelledAt;

    public Cancel(
            Long cancelAmount,
            String cancelReason
    ) {
        this.cancelAmount = cancelAmount;
        this.cancelReason = cancelReason;
        this.cancelledAt = Instant.now();
    }
}
