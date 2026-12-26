package com.uni.coinpremium.collector.adapter.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReconnectBackoffTest {

    private final ReconnectBackoff backoff = new ReconnectBackoff();

    @Test
    @DisplayName("실패할 때마다 두 배로 늘고 60초에서 멈춘다 (무작위로 최대 20% 추가)")
    void doublesUpToMax() {
        long[] expectedSeconds = {1, 2, 4, 8, 16, 32, 60, 60};

        for (long seconds : expectedSeconds) {
            assertThat(backoff.nextDelay().toMillis()).isBetween(seconds * 1000, seconds * 1200);
        }
    }

    @Test
    @DisplayName("오래 실패가 이어져도 60초(+20%)를 넘거나 음수가 되지 않는다")
    void staysBoundedAfterManyFailures() {
        for (int i = 0; i < 1000; i++) {
            backoff.nextDelay();
        }

        assertThat(backoff.nextDelay().toMillis()).isBetween(60_000L, 72_000L);
    }

    @Test
    @DisplayName("정상으로 돌아오면 다시 1초부터 시작한다")
    void restartsAfterReset() {
        backoff.nextDelay();
        backoff.nextDelay();

        backoff.reset();

        assertThat(backoff.failures()).isEqualTo(0);
        assertThat(backoff.nextDelay().toMillis()).isBetween(1_000L, 1_200L);
    }
}
