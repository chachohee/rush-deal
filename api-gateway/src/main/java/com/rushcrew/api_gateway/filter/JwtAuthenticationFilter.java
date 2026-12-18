package com.rushcrew.api_gateway.filter;

import com.rushcrew.api_gateway.blacklist.BlacklistService;
import com.rushcrew.api_gateway.config.GatewayProperties;
import com.rushcrew.api_gateway.exception.GatewayErrorCode;
import com.rushcrew.api_gateway.jwt.JwtDecoder;
import com.rushcrew.api_gateway.jwt.RequestTokenExtractor;
import com.rushcrew.api_gateway.model.UserInfo;
import com.rushcrew.common.exception.BusinessException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.security.SignatureException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter implements GlobalFilter, Ordered {

    private final JwtDecoder jwtDecoder;
    private final BlacklistService blacklistService;
    private final GatewayProperties gatewayProperties;

    private static final AntPathMatcher pathMatcher = new AntPathMatcher();

    private static final String USER_ID_HEADER = "X-User-Id";
    private static final String USER_EMAIL_HEADER = "X-User-Email";
    private static final String USER_ROLE_HEADER = "X-User-Role";

    @Override
    public Mono<Void> filter(
        ServerWebExchange exchange,
        GatewayFilterChain chain
    ) {
        Optional<String> normalized = normalizePath(exchange.getRequest());
        if (normalized.isEmpty() || isInternal(
            exchange.getRequest().getMethod().name(), normalized.get())) {
            return Mono.error(new BusinessException(GatewayErrorCode.NOT_FOUND));
        }
        String path = normalized.get();
        String method = exchange.getRequest().getMethod().name();

        if (isPublic(method, path)) {
            // 공개 경로도 클라이언트가 직접 넣은 X-User-* 헤더는 지우고 넘긴다
            return chain.filter(withoutUserHeaders(exchange));
        }

        Optional<String> extracted = RequestTokenExtractor.extractAccessToken(
            exchange.getRequest()
        );

        if (extracted.isEmpty()) {
            return Mono.error(new BusinessException(GatewayErrorCode.TOKEN_MISSING));
        }

        String accessToken = extracted.get();

        return validateToken(exchange, chain, accessToken);
    }

    // TOKEN 검증
    private Mono<Void> validateToken(
        ServerWebExchange exchange,
        GatewayFilterChain chain,
        String accessToken
    ) {
        return Mono.fromCallable(() ->
            jwtDecoder.validateAndGetClaims(accessToken)
        )
            .subscribeOn(Schedulers.boundedElastic())
            .onErrorResume(ExpiredJwtException.class, e ->
                Mono.error(new BusinessException(GatewayErrorCode.TOKEN_EXPIRED))
            )
            .onErrorResume(SignatureException.class, e ->
                Mono.error(
                    new BusinessException(GatewayErrorCode.TOKEN_SIGNATURE_INVALID)
                )
            )
            .onErrorMap(
                e -> e instanceof JwtException || e instanceof IllegalArgumentException,
                e -> new BusinessException(GatewayErrorCode.TOKEN_INVALID)
            )
            .flatMap(claims ->
                processClaims(exchange, chain, accessToken, claims)
            );
    }

    // BLACKLIST 체크
    private Mono<Void> processClaims(
        ServerWebExchange exchange,
        GatewayFilterChain chain,
        String accessToken,
        Claims claims
    ) {
        return validateClaims(exchange, claims)
            .flatMap(userInfo ->
                validateBlacklist(claims.getIssuedAt().toInstant(), accessToken, userInfo)
            )
            .flatMap(userInfo ->
                forwardRequestWithHeaders(exchange, chain, userInfo)
            );
    }

    // Claim 필수값 검증
    private Mono<UserInfo> validateClaims(
        ServerWebExchange exchange,
        Claims claims
    ) {
        String userId = claims.getSubject();
        String email = claims.get("email", String.class);
        String role = claims.get("role", String.class);
        String tokenType = claims.get("tokenType", String.class);

        if (userId == null || email == null || role == null
            || claims.getIssuedAt() == null || !"access".equals(tokenType)) {
            return Mono.error(new BusinessException(GatewayErrorCode.TOKEN_INVALID));
        }

        return Mono.just(new UserInfo(userId, email, role));
    }

    // 블랙리스트 검증
    private Mono<UserInfo> validateBlacklist(
        Instant issuedAt,
        String accessToken,
        UserInfo info
    ) {
        return blacklistService.isTokenBlacklisted(accessToken)
            .flatMap(isTokenBlacklisted -> {
                if (Boolean.TRUE.equals(isTokenBlacklisted)) {
                    return Mono.error(
                        new BusinessException(GatewayErrorCode.TOKEN_BLACKLISTED)
                    );
                }
                return blacklistService.isRevokedForUser(
                    Long.valueOf(info.userId()), issuedAt
                );
            })
            .flatMap(isUserBlacklisted -> {
                if (Boolean.TRUE.equals(isUserBlacklisted)) {
                    return Mono.error(
                        new BusinessException(GatewayErrorCode.TOKEN_BLACKLISTED)
                    );
                }
                return Mono.just(info);
            })
            .onErrorResume(e -> {
                // Redis 연결 실패 등의 에러는 블랙리스트 검증을 스킵하고 진행
                if (!(e instanceof BusinessException)) {
                    return Mono.just(info);
                }
                return Mono.error(e);
            });
    }

    // Header 주입 후 요청 전달
    private Mono<Void> forwardRequestWithHeaders(
        ServerWebExchange exchange,
        GatewayFilterChain chain,
        UserInfo userInfo
    ) {
        ServerHttpRequest authorizedRequest = exchange
            .getRequest()
            .mutate()
            .header(USER_ID_HEADER, userInfo.userId())
            .header(
                USER_EMAIL_HEADER,
                URLEncoder.encode(userInfo.email(), StandardCharsets.UTF_8)
            )
            .header(USER_ROLE_HEADER, userInfo.role())
            .build();

        return chain.filter(
            exchange.mutate().request(authorizedRequest).build()
        );
    }

    private ServerWebExchange withoutUserHeaders(ServerWebExchange exchange) {
        ServerHttpRequest request = exchange.getRequest().mutate()
            .headers(headers -> {
                headers.remove(USER_ID_HEADER);
                headers.remove(USER_EMAIL_HEADER);
                headers.remove(USER_ROLE_HEADER);
            })
            .build();
        return exchange.mutate().request(request).build();
    }

    // "//", ";param", 퍼센트 인코딩으로 경로 규칙을 피해 가지 못하게 세그먼트 단위로 정리한다.
    // "." / ".." / 인코딩된 "/" 가 들어 있으면 빈 값을 돌려주고 요청을 거절한다.
    private Optional<String> normalizePath(ServerHttpRequest request) {
        StringBuilder path = new StringBuilder();
        for (PathContainer.Element element : request.getPath().elements()) {
            if (!(element instanceof PathContainer.PathSegment segment)) {
                continue;
            }
            String value = segment.valueToMatch();
            if (value.equals(".") || value.equals("..") || value.contains("/")) {
                return Optional.empty();
            }
            path.append('/').append(value);
        }
        return Optional.of(path.isEmpty() ? "/" : path.toString());
    }

    private boolean isPublic(String method, String path) {
        return matchesAny(gatewayProperties.publicPaths(), method, path);
    }

    // 서비스끼리만 호출하는 경로는 외부에 열지 않는다
    private boolean isInternal(String method, String path) {
        return matchesAny(gatewayProperties.internalPaths(), method, path);
    }

    private boolean matchesAny(List<String> rules, String method, String path) {
        return rules.stream().anyMatch(rule -> matches(rule, method, path));
    }

    // 룰 포맷:
    //   "/api/v1/foo"        → 모든 메서드 매칭
    //   "GET:/api/v1/foo"    → GET 만 매칭 (콤마 구분으로 여러 메서드도 허용: "GET,HEAD:/path")
    private boolean matches(String rule, String method, String path) {
        int colon = rule.indexOf(':');
        if (colon < 0) {
            return pathMatcher.match(rule, path);
        }
        String methodsPart = rule.substring(0, colon);
        String pattern = rule.substring(colon + 1);
        for (String m : methodsPart.split(",")) {
            if (m.trim().equalsIgnoreCase(method)) {
                return pathMatcher.match(pattern, path);
            }
        }
        return false;
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
