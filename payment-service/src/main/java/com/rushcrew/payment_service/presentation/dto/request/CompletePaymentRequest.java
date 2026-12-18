package com.rushcrew.payment_service.presentation.dto.request;

import jakarta.validation.constraints.NotBlank;

public record CompletePaymentRequest(
        @NotBlank(message = "결제 ID는 필수입니다.")
        String portOnePaymentId
) {
}
