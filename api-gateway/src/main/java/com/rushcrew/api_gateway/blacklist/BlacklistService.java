package com.rushcrew.api_gateway.blacklist;

import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
@RequiredArgsConstructor
public class BlacklistService {

    private final ReactiveRedisTemplate<String, String> reactiveRedisTemplate;

    private static final String TOKEN_BLACKLIST_PREFIX = "blacklist:token:";
    private static final String USER_BLACKLIST_PREFIX = "blacklist:user:";

    /**
     * Access Token이 블랙리스트에 등록되어 있는지 확인
     */
    public Mono<Boolean> isTokenBlacklisted(String token) {
        String key = TOKEN_BLACKLIST_PREFIX + token;
        return reactiveRedisTemplate.hasKey(key);
    }

    /**
     * 전체 로그아웃 시각 이전에 발급된 토큰인지 확인.
     * 값에는 전체 로그아웃 시각(epoch 초)이 들어 있어, 그 뒤에 다시 로그인한 토큰은 통과한다.
     */
    public Mono<Boolean> isRevokedForUser(Long userId, Instant issuedAt) {
        return reactiveRedisTemplate.opsForValue()
            .get(USER_BLACKLIST_PREFIX + userId)
            .map(revokedAt -> issuedAt.getEpochSecond() < Long.parseLong(revokedAt))
            .defaultIfEmpty(false);
    }
}
