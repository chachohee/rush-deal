package com.rushcrew.api_gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

import com.rushcrew.api_gateway.blacklist.BlacklistService;
import com.rushcrew.api_gateway.config.GatewayProperties;
import com.rushcrew.api_gateway.exception.GatewayErrorCode;
import com.rushcrew.common.exception.BusinessException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import reactor.core.publisher.Mono;

@SpringBootTest
@ActiveProfiles("test")
class JwtAuthenticationFilterTest {

    @Autowired JwtAuthenticationFilter filter;
    @Autowired GatewayProperties properties;
    @MockitoBean BlacklistService blacklistService;
    @Value("${jwt.access.secret}") String secret;

    @BeforeEach
    void setUp() {
        given(blacklistService.isTokenBlacklisted(anyString())).willReturn(Mono.just(false));
        given(blacklistService.isRevokedForUser(anyLong(), any())).willReturn(Mono.just(false));
    }

    private String token(String type) {
        return Jwts.builder().subject("7").claim("email", "u@test.com").claim("role", "USER")
            .claim("tokenType", type).issuedAt(new Date())
            .expiration(new Date(System.currentTimeMillis() + 60_000))
            .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();
    }

    /** 필터를 통과해 뒤쪽 서비스로 넘어간 요청의 헤더 */
    private HttpHeaders forwarded(MockServerHttpRequest request) {
        AtomicReference<HttpHeaders> headers = new AtomicReference<>();
        filter.filter(MockServerWebExchange.from(request), exchange -> {
            headers.set(exchange.getRequest().getHeaders());
            return Mono.empty();
        }).block();
        return headers.get();
    }

    private void assertRejected(MockServerHttpRequest request, GatewayErrorCode expected) {
        assertThatThrownBy(() -> forwarded(request))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    @Test
    @DisplayName("공개 경로에서도 클라이언트가 넣은 X-User 헤더는 지워진다")
    void publicPath_stripsSpoofedHeaders() {
        HttpHeaders headers = forwarded(MockServerHttpRequest.get("/api/v1/timedeals")
            .header("X-User-Id", "1").header("X-User-Role", "MASTER")
            .header("X-User-Email", "a").build());

        assertThat(headers).doesNotContainKeys("X-User-Id", "X-User-Role", "X-User-Email");
    }

    @Test
    @DisplayName("로그인한 요청은 토큰의 사용자 정보로 헤더를 덮어쓴다")
    void authenticated_overridesHeaders() {
        HttpHeaders headers = forwarded(MockServerHttpRequest.get("/api/v1/orders")
            .header("Authorization", "Bearer " + token("access"))
            .header("X-User-Role", "MASTER").build());

        assertThat(headers.get("X-User-Role")).containsExactly("USER");
        assertThat(headers.get("X-User-Id")).containsExactly("7");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/v1/users/internal/users/1",
        "/api/v1/users//internal/users/1",
        "/api/v1/users/internal;x=1/users/1",
        "/api/v1/users/%69nternal/users/1",
        "/api/v1/users/me/../internal/users/1",
        "/internal/v1/payments/orders/1/cancel",
    })
    @DisplayName("내부용 경로는 로그인했어도, 경로를 비틀어도 막는다")
    void internalPaths_areBlocked(String path) {
        assertRejected(MockServerHttpRequest
            .method(HttpMethod.GET, java.net.URI.create(path))
            .header("Authorization", "Bearer " + token("access")).build(),
            GatewayErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("포인트 변경 API 와 사용자 생성 API 는 막고, 잔액 조회는 통과시킨다")
    void pointMutation_isBlocked() {
        String auth = "Bearer " + token("access");
        assertRejected(MockServerHttpRequest.post("/api/v1/points/use")
            .header("Authorization", auth).build(), GatewayErrorCode.NOT_FOUND);
        assertRejected(MockServerHttpRequest.post("/api/v1/users")
            .header("Authorization", auth).build(), GatewayErrorCode.NOT_FOUND);
        assertThat(forwarded(MockServerHttpRequest.get("/api/v1/points/balance")
            .header("Authorization", auth).build())).isNotNull();
    }

    @Test
    @DisplayName("형식이 틀린 토큰과 리프레시 토큰은 유효하지 않은 토큰으로 처리한다")
    void invalidTokens_areRejected() {
        for (String bad : new String[] {"", "abc", "eyJhbGciOiJub25lIn0.eyJzdWIiOiIxIn0.",
            token("refresh")}) {
            assertRejected(MockServerHttpRequest.get("/api/v1/orders")
                .header("Authorization", "Bearer " + bad).build(),
                GatewayErrorCode.TOKEN_INVALID);
        }
    }

    @Test
    @DisplayName("전체 로그아웃 이전에 발급된 토큰은 거절한다")
    void revokedUser_isRejected() {
        given(blacklistService.isRevokedForUser(anyLong(), any())).willReturn(Mono.just(true));

        assertRejected(MockServerHttpRequest.get("/api/v1/orders")
            .header("Authorization", "Bearer " + token("access")).build(),
            GatewayErrorCode.TOKEN_BLACKLISTED);
    }

    @Test
    @DisplayName("토큰 재발급과 결제 웹훅은 로그인 없이 통과한다")
    void refreshAndWebhook_arePublic() {
        assertThat(forwarded(MockServerHttpRequest.post("/api/v1/auth/token/refresh").build()))
            .isNotNull();
        assertThat(forwarded(MockServerHttpRequest.post("/api/v1/payments/webhook").build()))
            .isNotNull();
    }
}
