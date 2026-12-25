package com.uni.coinpremium.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkipLogThrottleTest {

    private static final Instant T0 = Instant.parse("2026-12-25T00:00:00Z");

    private final SkipLogThrottle throttle = new SkipLogThrottle();

    @Test
    @DisplayName("첫 건은 기다리지 않고 바로 찍는다 (장애를 바로 알 수 있게)")
    void logsFirstImmediately() {
        assertThat(throttle.record(T0)).isEqualTo(1);
    }

    @Test
    @DisplayName("10초 안에는 찍지 않고, 10초가 되면 그동안 모인 건수를 합쳐 한 번 찍는다")
    void collectsUntilInterval() {
        throttle.record(T0);

        assertThat(throttle.record(T0.plusSeconds(1))).isZero();
        assertThat(throttle.record(T0.plusMillis(9_999))).isZero();
        assertThat(throttle.record(T0.plusSeconds(10))).isEqualTo(3);   // 1초, 9.999초, 10초
    }

    @Test
    @DisplayName("찍고 나면 건수는 0부터 다시 센다")
    void restartsCountAfterLogging() {
        throttle.record(T0);
        throttle.record(T0.plusSeconds(10));

        assertThat(throttle.record(T0.plusSeconds(20))).isEqualTo(1);
    }
}
