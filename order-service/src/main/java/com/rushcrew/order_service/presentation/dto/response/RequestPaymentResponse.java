package com.rushcrew.order_service.presentation.dto.response;

import java.math.BigDecimal;
import java.util.UUID;

import com.rushcrew.order_service.application.command.dto.result.RequestPaymentResult;

public record RequestPaymentResponse(
	UUID orderId,
	String orderStatus,
	BigDecimal paymentAmount,
	UUID paymentId,
	String portOnePaymentId,
	String message
) {
	public static RequestPaymentResponse from(RequestPaymentResult result) {
		return new RequestPaymentResponse(
			result.orderId(),
			result.orderStatus(),
			result.paymentAmount(),
			result.paymentId(),
			result.portOnePaymentId(),
			result.portOnePaymentId() == null
				? "결제가 완료되었습니다. 7일 후 자동으로 구매 확정됩니다."
				: "결제가 준비되었습니다. 결제창에서 결제를 진행해주세요."
		);
	}
}
