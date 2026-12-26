package com.uni.coinpremium.premium.adapter.out.persistence;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Instant ↔ DB의 DATETIME 변환
 * DATETIME에는 시간대 정보가 없어서, 저장할 때도 읽을 때도 UTC로 약속한다
 */
final class UtcDateTime {

    private UtcDateTime() {}

    /** 저장·조회 조건용: Instant → DB에 넣을 UTC 시각 */
    static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** 읽기용: DB에서 꺼낸 UTC 시각 → Instant */
    static Instant toInstant(LocalDateTime utc) {
        return utc.toInstant(ZoneOffset.UTC);
    }
}
