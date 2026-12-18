package com.rushcrew.payment_service.infrastructure.scheduler;

import com.rushcrew.payment_service.application.PaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PaymentEventRetryScheduler {

    private final PaymentService paymentService;

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void resendUnsentEvents() {
        paymentService.resendUnsentCompletedEvents();
    }
}
