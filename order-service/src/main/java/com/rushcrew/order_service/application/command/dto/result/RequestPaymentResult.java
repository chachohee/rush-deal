package com.rushcrew.order_service.application.command.dto.result;

import java.math.BigDecimal;
import java.util.UUID;

import lombok.Builder;

/** paymentId, portOnePaymentId는 결제창이 필요 없는 0원 주문이면 null이다. */
@Builder
public record RequestPaymentResult(
	UUID orderId,
	String orderStatus,
	BigDecimal paymentAmount,
	UUID paymentId,
	String portOnePaymentId
) {}
