package com.rushcrew.auth_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.rushcrew.auth_service.auth.application.AuthService;
import com.rushcrew.auth_service.auth.application.client.UserClient;
import com.rushcrew.auth_service.auth.application.command.LoginCommand;
import com.rushcrew.auth_service.auth.application.command.LogoutAllCommand;
import com.rushcrew.auth_service.auth.application.command.LogoutCommand;
import com.rushcrew.auth_service.auth.application.command.RefreshCommand;
import com.rushcrew.auth_service.auth.application.command.SignUpCommand;
import com.rushcrew.auth_service.auth.application.result.LoginResult;
import com.rushcrew.auth_service.auth.application.result.UserInfoResult;
import com.rushcrew.auth_service.auth.application.result.VerifyPasswordResult;
import com.rushcrew.auth_service.auth.domain.exception.AuthErrorCode;
import com.rushcrew.common.exception.BusinessException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;

@SpringBootTest
@ActiveProfiles("test")
class TokenLifecycleIntegrationTest {

    static final GenericContainer<?> REDIS =
        new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        REDIS.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired AuthService authService;
    @Autowired StringRedisTemplate redis;
    @MockitoBean UserClient userClient;
    @Value("${auth.jwt.access.secret}") String accessSecret;

    @BeforeEach
    void setUp() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        given(userClient.verifyPassword(any()))
            .willReturn(new VerifyPasswordResult(7L, "u@test.com", "이름", "USER"));
        given(userClient.getUserById(7L))
            .willReturn(new UserInfoResult(7L, "u@test.com", "이름", "USER"));
    }

    private LoginResult login() {
        return authService.login(new LoginCommand("u@test.com", "pass1234!"));
    }

    @Test
    @DisplayName("재발급한 액세스 토큰에 이름이 아니라 이메일이 들어간다")
    void refresh_issuesTokenWithEmail() {
        String token = authService.refreshAccessToken(new RefreshCommand(login().refreshToken()));

        Claims claims = Jwts.parser()
            .verifyWith(Keys.hmacShaKeyFor(accessSecret.getBytes(StandardCharsets.UTF_8)))
            .build().parseSignedClaims(token).getPayload();
        assertThat(claims.getSubject()).isEqualTo("7");
        assertThat(claims.get("email", String.class)).isEqualTo("u@test.com");
    }

    @Test
    @DisplayName("리프레시 토큰이 없거나 형식이 틀리면 서버 오류가 아니라 인증 오류다")
    void refresh_withBadToken_isAuthError() {
        for (String bad : new String[] {null, "", "not-a-jwt"}) {
            assertThatThrownBy(() -> authService.refreshAccessToken(new RefreshCommand(bad)))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                    assertThat(e.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_TOKEN));
        }
    }

    @Test
    @DisplayName("로그아웃하면 리프레시 토큰을 다시 쓸 수 없고 액세스 토큰이 차단된다")
    void logout_revokesBothTokens() {
        LoginResult tokens = login();

        authService.logOut(new LogoutCommand(tokens.accessToken(), tokens.refreshToken()));

        assertThatThrownBy(() ->
            authService.refreshAccessToken(new RefreshCommand(tokens.refreshToken())))
            .isInstanceOf(BusinessException.class);
        assertThat(redis.hasKey("blacklist:token:" + tokens.accessToken())).isTrue();
    }

    @Test
    @DisplayName("전체 로그아웃은 시각을 남겨, 그 뒤에 발급된 토큰은 막지 않는다")
    void logoutAll_storesRevocationTime() {
        LoginResult first = login();
        LoginResult second = login();
        long before = System.currentTimeMillis() / 1000;

        authService.logoutFromAllDevices(new LogoutAllCommand(7L, first.accessToken()));

        long revokedAt = Long.parseLong(redis.opsForValue().get("blacklist:user:7"));
        assertThat(revokedAt).isBetween(before, System.currentTimeMillis() / 1000);
        assertThatThrownBy(() ->
            authService.refreshAccessToken(new RefreshCommand(second.refreshToken())))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("동시 로그인 한도를 넘으면 가장 오래된 세션부터 끊는다")
    void login_overLimit_revokesOldest() {
        LoginResult oldest = login();
        login();
        login();
        LoginResult latest = login();

        assertThatThrownBy(() ->
            authService.refreshAccessToken(new RefreshCommand(oldest.refreshToken())))
            .isInstanceOf(BusinessException.class);
        assertThat(authService.refreshAccessToken(new RefreshCommand(latest.refreshToken())))
            .isNotBlank();
    }

    @Test
    @DisplayName("공개 회원가입으로 관리자 계정을 만들 수 없다")
    void signUp_asMaster_isRejected() {
        assertThatThrownBy(() -> authService.signUp(
            new SignUpCommand("m@test.com", "pass1234!", "이름", "master")))
            .isInstanceOfSatisfying(BusinessException.class, e ->
                assertThat(e.getErrorCode()).isEqualTo(AuthErrorCode.SIGNUP_ROLE_NOT_ALLOWED));
        verify(userClient, never()).createUser(any());
    }
}
