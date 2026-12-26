package com.uni.coinpremium.collector.adapter.out.flag;

import com.uni.coinpremium.collector.application.port.out.CollectionSwitch;
import com.uni.coinpremium.contract.Exchange;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.ErrorCode;
import dev.openfeature.sdk.FlagEvaluationDetails;
import dev.openfeature.sdk.Reason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 거래소별 수집 허용 여부를 flagd 운영 플래그(collect-upbit, collect-binance)로 조회
 * - 평가에 실패하면(연결 전, 플래그 없음 등) 기본값 on → 플래그 시스템 장애가 수집을 멈추지 않게
 * - IN_PROCESS라 flagd 연결이 끊겨도 마지막으로 받은 값으로 평가된다 (실패가 아님)
 * - state DISABLED는 끄기가 아니라 기본값(on)이 된다 → 끈 줄 착각하기 쉬워 경고한다. 끌 때는 defaultVariant "off"
 * - 경고는 상태가 바뀔 때만 남긴다 (reconcile 루프가 몇 초마다 호출하므로)
 */
@Component
public class FlagdCollectionSwitch implements CollectionSwitch {

    private static final Logger log = LoggerFactory.getLogger(FlagdCollectionSwitch.class);
    private static final boolean DEFAULT_ENABLED = true;

    private final Client client;
    private final Map<Exchange, String> lastProblems = new ConcurrentHashMap<>();   // 거래소별 마지막 문제: 에러 코드 또는 DISABLED (정상이면 없음)

    public FlagdCollectionSwitch(Client client) {
        this.client = client;
    }

    @Override
    public boolean isEnabled(Exchange exchange) {
        String key = flagKey(exchange);
        FlagEvaluationDetails<Boolean> details = client.getBooleanDetails(key, DEFAULT_ENABLED);
        logOnChange(exchange, key, details);
        return !Boolean.FALSE.equals(details.getValue());   // 명시적으로 false일 때만 끔
    }

    /** 거래소 → 플래그 키 (거래소가 추가되면 컴파일 에러로 알려줌) */
    static String flagKey(Exchange exchange) {
        return switch (exchange) {
            case UPBIT -> "collect-upbit";
            case BINANCE -> "collect-binance";
        };
    }

    private void logOnChange(Exchange exchange, String key, FlagEvaluationDetails<Boolean> details) {
        ErrorCode error = details.getErrorCode();
        boolean disabled = Reason.DISABLED.name().equals(details.getReason());   // errorCode 없이 reason으로만 알 수 있음
        String problem = error != null ? error.name() : (disabled ? Reason.DISABLED.name() : null);
        String previous = (problem == null) ? lastProblems.remove(exchange) : lastProblems.put(exchange, problem);
        if (Objects.equals(problem, previous)) {
            return;
        }
        if (problem == null) {
            log.info("[flag] {} 평가 정상화", key);
        } else if (error == null) {
            log.warn("[flag] {} 플래그가 DISABLED - 꺼진 게 아니라 기본값(on)으로 수집 중. 끄려면 defaultVariant를 off로", key);
        } else if (error == ErrorCode.PROVIDER_NOT_READY) {
            // 기동 직후 flagd 연결 전에는 항상 나오므로 경고로 남기지 않음
            log.info("[flag] {} flagd 연결 전 - 기본값(on)으로 수집", key);
        } else {
            log.warn("[flag] {} 평가 실패({}) - 기본값(on)으로 수집: {}", key, error, details.getErrorMessage());
        }
    }
}
