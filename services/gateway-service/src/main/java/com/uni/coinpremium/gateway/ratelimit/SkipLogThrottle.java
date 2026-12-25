package com.uni.coinpremium.gateway.ratelimit;

import java.time.Duration;
import java.time.Instant;

/**
 * "요청 수 제한 건너뜀" 경고를 10초에 한 번으로 줄인다 (Valkey 장애 중 요청마다 찍히면 다른 로그가 묻힘)
 * 안 찍은 건도 세어 두었다가 다음 경고에 합쳐서 알려 준다
 */
class SkipLogThrottle {

    static final Duration INTERVAL = Duration.ofSeconds(10);

    private Instant lastLoggedAt;   // 마지막으로 경고를 찍은 시각 (아직 없으면 null)
    private long count;             // 그 뒤로 건너뛴 요청 수

    /**
     * 건너뛴 요청 1건을 기록한다
     *
     * @return 지금 경고를 찍어야 하면 지난 경고 뒤로 모인 건수(이번 건 포함), 아직이면 0
     */
    synchronized long record(Instant now) {   // 여러 요청이 동시에 들어와도 한 줄만 찍히게
        count++;
        if (lastLoggedAt != null && now.isBefore(lastLoggedAt.plus(INTERVAL))) {
            return 0;
        }
        long collected = count;
        lastLoggedAt = now;
        count = 0;
        return collected;
    }
}
