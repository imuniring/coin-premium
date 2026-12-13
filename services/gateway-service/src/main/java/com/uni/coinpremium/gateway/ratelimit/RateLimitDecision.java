package com.uni.coinpremium.gateway.ratelimit;

import java.time.Duration;

/**
 * 요청 하나를 센 결과
 *
 * @param allowed    한도 안이면 true
 * @param limit      창 하나의 한도
 * @param remaining  이 창에서 더 보낼 수 있는 수 (넘었으면 0)
 * @param resetAfter 창이 끝날 때까지 남은 시간
 */
public record RateLimitDecision(boolean allowed, int limit, int remaining, Duration resetAfter) {

    static RateLimitDecision of(int limit, long count, Duration resetAfter) {
        return new RateLimitDecision(count <= limit, limit, (int) Math.max(0, limit - count), resetAfter);
    }

    /** Retry-After 헤더 값 (초). 올림: 0.2초 남았으면 1초 (0이면 "지금 다시 해도 됨"으로 읽혀 바로 또 429) */
    public long retryAfterSeconds() {
        return Math.max(1, (resetAfter.toMillis() + 999) / 1000);
    }
}
