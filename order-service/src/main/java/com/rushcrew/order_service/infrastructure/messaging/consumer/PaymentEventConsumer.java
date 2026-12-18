package com.rushcrew.order_service.infrastructure.messaging.consumer;

import java.util.UUID;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rushcrew.order_service.application.command.service.CompletePaymentService;
import com.rushcrew.order_service.application.port.out.PaymentPort;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 결제 서비스가 PortOne에서 결제를 확인한 뒤 보내는 payment.completed를 받는다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentEventConsumer {

	private final CompletePaymentService completePaymentService;
	private final PaymentPort paymentPort;
	private final ObjectMapper objectMapper;

	@KafkaListener(topics = "payment.completed", groupId = "order-payment")
	public void onPaymentCompleted(String message) throws JsonProcessingException {
		UUID orderId = UUID.fromString(objectMapper.readTree(message).path("orderId").asText());

		if (!completePaymentService.completePayment(orderId)) {
			log.warn("이미 취소된 주문이 결제되어 결제를 되돌립니다: orderId={}", orderId);
			paymentPort.cancelPayment(orderId, "취소된 주문의 결제 자동 환불");
		}
	}
}
