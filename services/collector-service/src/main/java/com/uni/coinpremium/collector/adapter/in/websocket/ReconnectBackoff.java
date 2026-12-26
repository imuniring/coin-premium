package com.uni.coinpremium.collector.adapter.in.websocket;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 재연결 대기 시간: 실패가 이어질수록 길게 (1초 → 2초 → 4초 ... 최대 60초)
 * 여기에 0~20%를 무작위로 더한다 (여러 클라이언트가 같은 순간에 몰려 재연결하지 않게)
 */
class ReconnectBackoff {

    private static final Duration INITIAL = Duration.ofSeconds(1);
    private static final Duration MAX = Duration.ofSeconds(60);
    private static final int MAX_DOUBLINGS = 16;   // 실패 횟수가 아주 커져도 계산이 넘치지 않게 (이미 60초를 넘은 뒤라 결과는 같음)

    private final AtomicInteger failures = new AtomicInteger();   // 연속 실패 횟수

    /** 실패를 한 번 더하고, 이번에 기다릴 시간을 알려 준다 */
    Duration nextDelay() {
        int doublings = Math.min(failures.getAndIncrement(), MAX_DOUBLINGS);
        long base = Math.min(MAX.toMillis(), INITIAL.toMillis() << doublings);
        long jitter = ThreadLocalRandom.current().nextLong(base / 5 + 1);
        return Duration.ofMillis(base + jitter);
    }

    /** 정상으로 돌아왔으니 다음 실패는 다시 1초부터 */
    void reset() {
        failures.set(0);
    }

    int failures() {
        return failures.get();
    }
}
