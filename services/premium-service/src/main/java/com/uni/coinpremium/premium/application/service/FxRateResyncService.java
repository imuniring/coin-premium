package com.uni.coinpremium.premium.application.service;

import com.uni.coinpremium.premium.application.port.out.FxRateHistory;
import com.uni.coinpremium.premium.application.port.out.MarketDataRepository;
import com.uni.coinpremium.premium.domain.FxRate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Optional;

/**
 * Valkey 환율 자가 복구
 * - Valkey 데이터가 사라지면(볼륨 삭제·영속성 없는 환경) 환율 키가 없어지고,
 *   collector는 같은 날짜 환율을 다시 발행하지 않아 다음 고시까지 김프 계산이 멈춘다
 * - DB 이력의 최신 환율과 비교해 Valkey가 비었거나 오래됐으면 다시 채운다
 * - 실시간 조회는 계속 Valkey만 본다 (DB는 복구 원본으로만 사용)
 */
@Service
public class FxRateResyncService {

    private static final Logger log = LoggerFactory.getLogger(FxRateResyncService.class);

    private final FxRateHistory fxRateHistory;
    private final MarketDataRepository marketData;
    private final Clock clock;

    public FxRateResyncService(FxRateHistory fxRateHistory, MarketDataRepository marketData, Clock clock) {
        this.fxRateHistory = fxRateHistory;
        this.marketData = marketData;
        this.clock = clock;
    }

    /** Valkey 환율이 없거나 DB 최신보다 오래됐으면 DB 값으로 다시 채운다 */
    public void resync() {
        Optional<FxRate> latest = fxRateHistory.findLatestPublishedUpTo(clock.instant());
        if (latest.isEmpty()) {
            return;   // 기동 직후 등 이력이 아직 없음 → 복구할 원본이 없다
        }
        FxRate source = latest.get();

        Optional<FxRate> current = marketData.findFxRate();
        if (current.isPresent() && !current.get().publishedAt().isBefore(source.publishedAt())) {
            return;   // Valkey가 DB와 같거나 더 최신 → 정상
        }

        // SAVE_IF_NEWER라 비교 직후 리스너가 더 새 환율을 넣었어도 덮어쓰지 않는다
        marketData.saveFxRate(source);
        log.atWarn()
                .addKeyValue("reason", current.isEmpty() ? "missing" : "stale")
                .addKeyValue("rate", source.rate())
                .addKeyValue("publishedAt", source.publishedAt())
                .log("[fx-resync] Valkey 환율 복구 ({}) - rate={}, publishedAt={}",
                        current.isEmpty() ? "없음" : "오래됨", source.rate(), source.publishedAt());
    }
}
