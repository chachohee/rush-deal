package com.rushcrew.order_service.infrastructure.client.payment;

import java.util.UUID;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import com.rushcrew.order_service.infrastructure.client.payment.dto.PaymentCancelRequest;
import com.rushcrew.order_service.infrastructure.client.payment.dto.PaymentPrepareResponse;
import com.rushcrew.order_service.infrastructure.client.payment.dto.PaymentRequest;

@FeignClient(name = "payment-service")
public interface PaymentFeignClient {

	@PostMapping("/api/v1/payments")
	PaymentPrepareResponse requestPayment(@RequestBody PaymentRequest request);

	@PostMapping("/internal/v1/payments/orders/{orderId}/cancel")
	void cancelPayment(@PathVariable("orderId") UUID orderId, @RequestBody PaymentCancelRequest request);
}
