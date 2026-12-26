package com.uni.coinpremium.premium.adapter.out.flag;

import com.uni.coinpremium.premium.application.port.out.BackfillSwitch;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.FlagEvaluationDetails;
import dev.openfeature.sdk.Reason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 백필 허용 여부를 flagd 운영 플래그(backfill-enabled)로 조회
 * - 평가에 실패하면(연결 전, 플래그 없음 등) 기본값 on → 플래그 시스템 장애가 백필을 멈추지 않게
 * - IN_PROCESS라 flagd 연결이 끊겨도 마지막으로 받은 값으로 평가된다 (실패가 아님)
 * - state DISABLED는 끄기가 아니라 기본값(on)이 된다 → 끈 줄 착각하기 쉬워 경고한다. 끌 때는 defaultVariant "off"
 * - 10분마다 한 번 불리므로 실패는 그때마다 기록한다 (collector처럼 상태 변화만 기록할 필요 없음)
 */
@Component
public class FlagdBackfillSwitch implements BackfillSwitch {

    private static final Logger log = LoggerFactory.getLogger(FlagdBackfillSwitch.class);
    static final String FLAG_KEY = "backfill-enabled";
    private static final boolean DEFAULT_ENABLED = true;

    private final Client client;

    public FlagdBackfillSwitch(Client client) {
        this.client = client;
    }

    @Override
    public boolean isEnabled() {
        FlagEvaluationDetails<Boolean> details = client.getBooleanDetails(FLAG_KEY, DEFAULT_ENABLED);
        if (details.getErrorCode() != null) {
            log.warn("[flag] {} 평가 실패({}) - 기본값(on)으로 백필 실행: {}",
                    FLAG_KEY, details.getErrorCode(), details.getErrorMessage());
        } else if (Reason.DISABLED.name().equals(details.getReason())) {   // errorCode 없이 reason으로만 알 수 있음
            log.warn("[flag] {} 플래그가 DISABLED - 꺼진 게 아니라 기본값(on)으로 백필 실행. 끄려면 defaultVariant를 off로", FLAG_KEY);
        }
        return !Boolean.FALSE.equals(details.getValue());   // 명시적으로 false일 때만 끔
    }
}
