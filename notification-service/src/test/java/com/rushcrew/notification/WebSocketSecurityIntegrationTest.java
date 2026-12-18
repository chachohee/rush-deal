package com.rushcrew.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.rushcrew.notification.application.NotificationService;
import com.rushcrew.notification.domain.NotificationType;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

class WebSocketSecurityIntegrationTest extends IntegrationTestBase {

    @LocalServerPort int port;
    @Value("${jwt.access.secret}") String secret;
    @Autowired NotificationService notificationService;

    private StompSession connect(long userId) throws Exception {
        String token = Jwts.builder().subject(String.valueOf(userId))
            .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();
        StompHeaders headers = new StompHeaders();
        headers.add("Authorization", "Bearer " + token);
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        return client.connectAsync("ws://localhost:" + port + "/api/v1/notifications/ws",
            new WebSocketHttpHeaders(), headers, new StompSessionHandlerAdapter() {})
            .get(10, TimeUnit.SECONDS);
    }

    private List<String> subscribe(StompSession session, String destination) {
        List<String> received = new CopyOnWriteArrayList<>();
        session.subscribe(destination, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add("message");
            }
        });
        return received;
    }

    @Test
    @DisplayName("본인 알림은 받고, 다른 사람 알림까지 받는 구독은 서버가 연결을 끊는다")
    void subscription_isLimitedToOwnQueue() throws Exception {
        StompSession attacker = connect(2L);
        List<String> stolen = subscribe(attacker, "/queue/**");
        await().atMost(Duration.ofSeconds(10)).until(() -> !attacker.isConnected());

        StompSession owner = connect(1L);
        List<String> own = subscribe(owner, "/user/queue/notifications");
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(300))
            .untilAsserted(() -> {
                notificationService.create(1L, NotificationType.ORDER_PAID, "제목", "내용", "/orders/1");
                assertThat(own).isNotEmpty();
            });

        assertThat(stolen).isEmpty();
        owner.disconnect();
    }
}
