package com.uni.coinpremium.premium.adapter.out.persistence;

import com.uni.coinpremium.premium.application.port.out.PremiumSnapshotRepository;
import com.uni.coinpremium.premium.application.port.out.SnapshotTimeline;
import com.uni.coinpremium.premium.application.service.PremiumSnapshot;
import com.uni.coinpremium.premium.domain.SnapshotSource;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

import static com.uni.coinpremium.premium.adapter.out.persistence.UtcDateTime.toInstant;
import static com.uni.coinpremium.premium.adapter.out.persistence.UtcDateTime.utc;
import static com.uni.coinpremium.premium.jooq.Tables.PREMIUM_SNAPSHOT;

/**
 * jOOQ 기반 스냅샷 저장
 */
@Repository
public class JooqPremiumSnapshotRepository implements PremiumSnapshotRepository, SnapshotTimeline {

    private final DSLContext dsl;

    public JooqPremiumSnapshotRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public boolean save(PremiumSnapshot s, Instant capturedAt, SnapshotSource source) {
        int inserted = dsl.insertInto(PREMIUM_SNAPSHOT)
                .set(PREMIUM_SNAPSHOT.SYMBOL, s.premium().symbol())
                .set(PREMIUM_SNAPSHOT.PREMIUM_RATE, s.premium().rate())
                .set(PREMIUM_SNAPSHOT.DOMESTIC_PRICE, s.domestic().price())
                .set(PREMIUM_SNAPSHOT.FOREIGN_PRICE, s.foreign().price())
                .set(PREMIUM_SNAPSHOT.EXCHANGE_RATE, s.fxRate().rate())
                .set(PREMIUM_SNAPSHOT.DOMESTIC_TRADED_AT, utc(s.domestic().tradedAt()))
                .set(PREMIUM_SNAPSHOT.FOREIGN_TRADED_AT, utc(s.foreign().tradedAt()))
                .set(PREMIUM_SNAPSHOT.FX_PUBLISHED_AT, utc(s.fxRate().publishedAt()))
                .set(PREMIUM_SNAPSHOT.CAPTURED_AT, utc(capturedAt))
                .set(PREMIUM_SNAPSHOT.SOURCE, source.name())
                .onDuplicateKeyIgnore()   // 같은 (symbol, captured_at)이 있으면 조용히 건너뜀
                .execute();
        return inserted == 1;
    }

    @Override
    public List<Instant> capturedMinutes(String symbol, Instant from, Instant to) {
        return dsl.select(PREMIUM_SNAPSHOT.CAPTURED_AT)
                .from(PREMIUM_SNAPSHOT)
                .where(PREMIUM_SNAPSHOT.SYMBOL.eq(symbol)
                        .and(PREMIUM_SNAPSHOT.CAPTURED_AT.ge(utc(from)))
                        .and(PREMIUM_SNAPSHOT.CAPTURED_AT.lt(utc(to))))
                .fetch(r -> toInstant(r.value1()));   // DB의 UTC 시각 → Instant
    }
}
