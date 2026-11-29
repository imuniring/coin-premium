package com.uni.coinpremium.premium.adapter.in.scheduler;

import com.uni.coinpremium.premium.application.exception.MarketDataUnavailableException;
import com.uni.coinpremium.premium.application.service.FxRateResyncService;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Valkey 환율 자가 복구 스케줄러: 1분마다 DB 이력과 비교
 * - SAVE_IF_NEWER라 여러 인스턴스가 동시에 해도 결과가 같다 → ShedLock 없음
 * - 락이 Valkey에 있어서, 락을 쓰면 Valkey 이상 시 복구 자체가 막힐 수도 있다
 */
@Component
public class FxRateResyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(FxRateResyncScheduler.class);

    private final FxRateResyncService resyncService;

    public FxRateResyncScheduler(FxRateResyncService resyncService) {
        this.resyncService = resyncService;
    }

    @Scheduled(
            initialDelayString = "${premium.fx-resync.initial-delay:PT10S}",   // 기동 직후엔 리스너가 토픽을 다시 읽는 중
            fixedDelayString = "${premium.fx-resync.interval:PT1M}"
    )
    public void run() {
        // catch 로그에도 jobId가 남도록 MDC를 바깥에서 연다 (트러블슈팅 015)
        try (var job = MDC.putCloseable("job", "fx-resync");
             var jobId = MDC.putCloseable("jobId", UUID.randomUUID().toString())) {
            try {
                resyncService.resync();
            } catch (MarketDataUnavailableException e) {
                // Valkey 장애 자체는 조회·스냅샷 로그로 보이므로 여기선 조용히 다음 회차로
                log.debug("[fx-resync] Valkey 장애로 건너뜀 - 다음 회차에 재시도");
            } catch (Exception e) {
                // DB 장애 등: 복구 확인을 못 했다는 사실은 남긴다
                log.warn("[fx-resync] 환율 복구 확인 실패", e);
            }
        }
    }
}
