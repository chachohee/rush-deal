package com.rushcrew.order_service.infrastructure.client.payment.dto;

import java.util.UUID;

public record PaymentPrepareResponse(
	UUID paymentId,
	String portOnePaymentId,
	Long amount,
	String status
) {}
