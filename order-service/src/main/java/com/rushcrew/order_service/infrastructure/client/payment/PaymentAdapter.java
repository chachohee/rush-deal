package com.rushcrew.order_service.infrastructure.client.payment;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.order_service.application.port.out.PaymentPort;
import com.rushcrew.order_service.global.advice.OrderErrorCode;
import com.rushcrew.order_service.infrastructure.client.payment.dto.PaymentCancelRequest;
import com.rushcrew.order_service.infrastructure.client.payment.dto.PaymentPrepareResponse;
import com.rushcrew.order_service.infrastructure.client.payment.dto.PaymentRequest;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentAdapter implements PaymentPort {

	private final PaymentFeignClient paymentFeignClient;

	@Override
	public PreparedPayment preparePayment(UUID orderId, BigDecimal amount) {
		try {
			PaymentPrepareResponse response = paymentFeignClient.requestPayment(
				PaymentRequest.builder().orderId(orderId).totalAmount(amount).build());
			return new PreparedPayment(response.paymentId(), response.portOnePaymentId());
		} catch (FeignException e) {
			log.error("결제 준비 실패: orderId={}, status={}, body={}", orderId, e.status(), e.contentUTF8());
			throw new BusinessException(OrderErrorCode.PAYMENT_FAILED);
		}
	}

	@Override
	public void cancelPayment(UUID orderId, String reason) {
		try {
			paymentFeignClient.cancelPayment(orderId, new PaymentCancelRequest(reason));
		} catch (FeignException e) {
			log.error("결제 취소 실패: orderId={}, status={}, body={}", orderId, e.status(), e.contentUTF8());
			throw new BusinessException(OrderErrorCode.PAYMENT_CANCEL_FAILED);
		}
	}
}
