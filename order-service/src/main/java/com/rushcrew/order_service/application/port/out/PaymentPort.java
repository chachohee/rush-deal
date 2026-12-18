package com.rushcrew.order_service.application.port.out;

import java.math.BigDecimal;
import java.util.UUID;

public interface PaymentPort {

	/** 결제를 준비한다. 돈이 빠져나가는 것은 사용자가 PortOne 결제창에서 결제한 뒤다. */
	PreparedPayment preparePayment(UUID orderId, BigDecimal amount);

	/** 결제를 취소하고 돈을 돌려준다. 실패하면 예외를 던진다. */
	void cancelPayment(UUID orderId, String reason);

	record PreparedPayment(UUID paymentId, String portOnePaymentId) {}
}
