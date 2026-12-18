package com.rushcrew.payment_service.infrastructure.config;

import io.portone.sdk.server.payment.PaymentClient;
import io.portone.sdk.server.webhook.WebhookVerifier;
import java.security.SecureRandom;
import java.util.Base64;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

@Slf4j
@Configuration
public class PortOneConfig {

    @Bean
    public PaymentClient portonePaymentClient(PortOneSecretProperties secret) {
        return new PaymentClient(
                secret.api(),
                "https://api.portone.io",
                secret.storeId());
    }

    @Bean
    public WebhookVerifier portoneWebhookVerifier(PortOneSecretProperties secret) {
        if (!StringUtils.hasText(secret.webhook())) {
            // 키가 없어도 0원 결제·취소는 쓸 수 있게 서버는 띄운다. 임의의 키를 쓰므로 웹훅은 모두 거절된다.
            log.warn("PORTONE_WEBHOOK 이 비어 있어 PortOne 웹훅을 모두 거절합니다.");
            byte[] randomKey = new byte[32];
            new SecureRandom().nextBytes(randomKey);
            return new WebhookVerifier(Base64.getEncoder().encodeToString(randomKey));
        }
        return new WebhookVerifier(secret.webhook());
    }
}
