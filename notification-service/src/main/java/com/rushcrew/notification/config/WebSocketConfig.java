package com.rushcrew.notification.config;

import io.jsonwebtoken.Claims;
import java.security.Principal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Slf4j
@Configuration
@EnableWebSocketMessageBroker
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final JwtDecoder jwtDecoder;

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/api/v1/notifications/ws").setAllowedOriginPatterns("*");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/queue", "/topic");
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (accessor != null && StompCommand.CONNECT.equals(accessor.getCommand())) {
                    String token = extractToken(accessor.getFirstNativeHeader("Authorization"));
                    if (token == null) {
                        log.warn("[WS] CONNECT without Authorization header");
                        throw new MessageDeliveryException(message, "인증이 필요합니다.");
                    }
                    try {
                        Claims claims = jwtDecoder.parse(token);
                        String userId = claims.getSubject();
                        accessor.setUser((Principal) () -> userId);
                        log.info("[WS] CONNECT authenticated userId={}", userId);
                    } catch (Exception e) {
                        log.warn("[WS] CONNECT JWT 검증 실패: {}", e.getMessage());
                        throw new MessageDeliveryException(message, "유효하지 않은 토큰입니다.");
                    }
                }
                // 본인 알림(/user/queue/**)만 구독할 수 있다.
                // 막지 않으면 "/queue/**" 처럼 구독해 다른 사람의 알림까지 받을 수 있다.
                if (accessor != null && StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
                    String destination = accessor.getDestination();
                    if (accessor.getUser() == null || destination == null
                        || !destination.startsWith("/user/queue/")) {
                        log.warn("[WS] 허용되지 않은 구독: {}", destination);
                        throw new MessageDeliveryException(message, "구독할 수 없는 경로입니다.");
                    }
                }
                // 서버가 알림을 보내기만 하는 연결이라 클라이언트의 SEND 는 받지 않는다
                if (accessor != null && StompCommand.SEND.equals(accessor.getCommand())) {
                    throw new MessageDeliveryException(message, "메시지를 보낼 수 없습니다.");
                }
                return message;
            }
        });
    }

    private String extractToken(String header) {
        if (header == null) return null;
        if (header.startsWith("Bearer ")) return header.substring(7);
        return header;
    }
}
