package com.rushcrew.payment_service.infrastructure.event;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentEventProducer {

    private static final String PAYMENT_COMPLETED_TOPIC = "payment.completed";

    private final KafkaTemplate<String, Object> kafkaTemplate;

    /** Kafka가 받았다는 응답까지 기다린다. 실패하면 예외를 던져 호출한 쪽이 다시 보내게 한다. */
    public void publishPaymentCompleted(PaymentCompletedEvent event) throws Exception {
        kafkaTemplate.send(PAYMENT_COMPLETED_TOPIC, event.orderId().toString(), event)
                .get(10, TimeUnit.SECONDS);
        log.info("결제 완료 이벤트 발행: paymentId={}, orderId={}", event.paymentId(), event.orderId());
    }
}
