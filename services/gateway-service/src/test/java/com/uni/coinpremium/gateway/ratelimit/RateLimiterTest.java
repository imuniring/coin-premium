package com.uni.coinpremium.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.uni.coinpremium.gateway.TestcontainersConfig;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 한도 3, 창 1초로 낮춰서 실제 Valkey(컨테이너)에 센다
 * 테스트마다 다른 키 id를 써서 서로의 숫자가 섞이지 않게 함
 */
@SpringBootTest(properties = {
        "gateway.rate-limit.client-limit=3",
        "gateway.rate-limit.window=1s"
})
@Import(TestcontainersConfig.class)
class RateLimiterTest {

    private static final AtomicLong NEXT_ID = new AtomicLong(1_000);

    @Autowired
    RateLimiter rateLimiter;

    @Autowired
    StringRedisTemplate redis;

    @Test
    @DisplayName("한도 안에서는 통과하고 남은 수가 하나씩 줄어든다")
    void remainingDecreases() {
        long id = NEXT_ID.getAndIncrement();

        assertThat(rateLimiter.tryAcquire(id).remaining()).isEqualTo(2);
        assertThat(rateLimiter.tryAcquire(id).remaining()).isEqualTo(1);

        RateLimitDecision third = rateLimiter.tryAcquire(id);
        assertThat(third.allowed()).isTrue();
        assertThat(third.remaining()).isZero();
    }

    @Test
    @DisplayName("한도를 넘으면 거절하고, 창이 끝날 때까지 남은 시간을 알려 준다")
    void rejectsOverLimit() {
        long id = NEXT_ID.getAndIncrement();
        for (int i = 0; i < 3; i++) {
            rateLimiter.tryAcquire(id);
        }

        RateLimitDecision fourth = rateLimiter.tryAcquire(id);

        assertThat(fourth.allowed()).isFalse();
        assertThat(fourth.remaining()).isZero();
        assertThat(fourth.resetAfter()).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(1));
        assertThat(fourth.retryAfterSeconds()).isEqualTo(1);
    }

    @Test
    @DisplayName("키마다 따로 센다")
    void countsPerKey() {
        long busy = NEXT_ID.getAndIncrement();
        long quiet = NEXT_ID.getAndIncrement();
        for (int i = 0; i < 4; i++) {
            rateLimiter.tryAcquire(busy);
        }

        assertThat(rateLimiter.tryAcquire(quiet).allowed()).isTrue();
    }

    @Test
    @DisplayName("창이 끝나면 처음부터 다시 센다")
    void resetsAfterWindow() throws InterruptedException {
        long id = NEXT_ID.getAndIncrement();
        for (int i = 0; i < 4; i++) {
            rateLimiter.tryAcquire(id);
        }

        Thread.sleep(1_100);   // 창 1초 + 여유

        RateLimitDecision next = rateLimiter.tryAcquire(id);
        assertThat(next.allowed()).isTrue();
        assertThat(next.remaining()).isEqualTo(2);
    }

    @Test
    @DisplayName("만료 시각 없이 남은 키는 다시 창을 걸어 영원히 막히지 않게 한다")
    void repairsKeyWithoutExpiry() {
        long id = NEXT_ID.getAndIncrement();
        String key = RateLimiter.KEY_PREFIX + id;
        redis.opsForValue().set(key, "100");   // 만료 없이 큰 숫자가 남은 상황 (누가 손으로 SET 했거나 PEXPIRE가 빠짐)

        RateLimitDecision decision = rateLimiter.tryAcquire(id);

        assertThat(decision.allowed()).isFalse();   // 이번 창은 이미 넘은 상태
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isPositive();   // 하지만 이제 만료가 걸려 1초 뒤엔 풀림
    }
}
