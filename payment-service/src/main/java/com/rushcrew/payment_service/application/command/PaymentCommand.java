package com.rushcrew.payment_service.application.command;

import java.util.UUID;

public record PaymentCommand(
        UUID orderId,
        Long totalAmount
) {
}
