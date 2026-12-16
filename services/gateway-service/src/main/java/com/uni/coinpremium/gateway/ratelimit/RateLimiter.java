package com.uni.coinpremium.gateway.ratelimit;

import java.time.Duration;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * API Key별 요청 수를 Valkey에서 센다 (gateway가 여러 대여도 같은 숫자를 봄)
 * 세기와 만료 걸기는 Lua 스크립트 하나로 Valkey 안에서 한 번에 처리한다 (fixed-window.lua)
 */
@Component
public class RateLimiter {

    /** Valkey는 premium·collector와 같이 쓰는 공용 게시판이라 gateway 구역을 앞부분으로 나눈다 */
    static final String KEY_PREFIX = "gateway:rate-limit:";

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> SCRIPT =
            RedisScript.of(new ClassPathResource("ratelimit/fixed-window.lua"), List.class);

    private final StringRedisTemplate redis;
    private final RateLimitProperties properties;

    public RateLimiter(StringRedisTemplate redis, RateLimitProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    /** 요청 하나를 세고 한도 안인지 알려 준다 (한도를 넘은 요청도 센다: 창 끝은 첫 요청 때 정해져서 늘어나지 않음) */
    public RateLimitDecision tryAcquire(long apiKeyId) {
        @SuppressWarnings("unchecked")
        List<Long> result = redis.execute(SCRIPT, List.of(KEY_PREFIX + apiKeyId),
                String.valueOf(properties.window().toMillis()));
        long count = result.get(0);
        long ttlMillis = result.get(1);
        return RateLimitDecision.of(properties.clientLimit(), count, Duration.ofMillis(ttlMillis));
    }
}
