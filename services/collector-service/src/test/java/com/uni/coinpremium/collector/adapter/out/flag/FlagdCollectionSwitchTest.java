package com.uni.coinpremium.collector.adapter.out.flag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.uni.coinpremium.contract.Exchange;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.ErrorCode;
import dev.openfeature.sdk.FlagEvaluationDetails;
import dev.openfeature.sdk.Reason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class FlagdCollectionSwitchTest {

    private final Client client = mock(Client.class);
    private final FlagdCollectionSwitch collectionSwitch = new FlagdCollectionSwitch(client);

    @Test
    @DisplayName("플래그가 on이면 수집 허용")
    void enabledWhenFlagOn() {
        stub("collect-upbit", success(true));

        assertThat(collectionSwitch.isEnabled(Exchange.UPBIT)).isTrue();
    }

    @Test
    @DisplayName("플래그가 off면 수집 중단")
    void disabledWhenFlagOff() {
        stub("collect-binance", success(false));

        assertThat(collectionSwitch.isEnabled(Exchange.BINANCE)).isFalse();
    }

    @Test
    @DisplayName("평가에 실패하면 기본값 on으로 수집 유지")
    void enabledWhenEvaluationFails() {
        // SDK는 실패 시 기본값과 reason ERROR, errorCode를 채워 돌려준다
        stub("collect-upbit", failure(ErrorCode.FLAG_NOT_FOUND));

        assertThat(collectionSwitch.isEnabled(Exchange.UPBIT)).isTrue();
    }

    @Test
    @DisplayName("flagd 연결 전에도 기본값 on으로 수집 유지")
    void enabledWhenProviderNotReady() {
        stub("collect-binance", failure(ErrorCode.PROVIDER_NOT_READY));

        assertThat(collectionSwitch.isEnabled(Exchange.BINANCE)).isTrue();
    }

    @Test
    @DisplayName("플래그가 DISABLED면 켜진 채로 돌고, 착각하지 않게 한 번만 경고한다")
    void warnsWhenFlagDisabled() {
        stub("collect-upbit", disabled());
        Logger logger = (Logger) LoggerFactory.getLogger(FlagdCollectionSwitch.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();   // 찍힌 로그를 목록으로 모아 줌
        logs.start();
        logger.addAppender(logs);

        try {
            for (int i = 0; i < 3; i++) {   // 몇 초마다 불리므로 같은 경고를 반복하지 않아야 함
                assertThat(collectionSwitch.isEnabled(Exchange.UPBIT)).isTrue();
            }
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.getFirst().getFormattedMessage()).contains("DISABLED", "기본값(on)");
    }

    @Test
    @DisplayName("거래소마다 플래그 키가 정해져 있다 (flags.flagd.json과 일치)")
    void flagKeys() {
        assertThat(FlagdCollectionSwitch.flagKey(Exchange.UPBIT)).isEqualTo("collect-upbit");
        assertThat(FlagdCollectionSwitch.flagKey(Exchange.BINANCE)).isEqualTo("collect-binance");
    }

    private void stub(String key, FlagEvaluationDetails<Boolean> details) {
        when(client.getBooleanDetails(key, true)).thenReturn(details);
    }

    private static FlagEvaluationDetails<Boolean> success(boolean value) {
        return FlagEvaluationDetails.<Boolean>builder()
                .value(value)
                .reason(Reason.STATIC.toString())
                .build();
    }

    private static FlagEvaluationDetails<Boolean> disabled() {
        return FlagEvaluationDetails.<Boolean>builder()
                .value(true)   // 요청한 기본값
                .reason(Reason.DISABLED.toString())
                .build();      // errorCode 없음 (실측: ADR 0032)
    }

    private static FlagEvaluationDetails<Boolean> failure(ErrorCode code) {
        return FlagEvaluationDetails.<Boolean>builder()
                .value(true)   // 요청한 기본값
                .reason(Reason.ERROR.toString())
                .errorCode(code)
                .errorMessage("test")
                .build();
    }
}
