package com.uni.coinpremium.premium.adapter.out.flag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.ErrorCode;
import dev.openfeature.sdk.FlagEvaluationDetails;
import dev.openfeature.sdk.Reason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class FlagdBackfillSwitchTest {

    private final Client client = mock(Client.class);
    private final FlagdBackfillSwitch backfillSwitch = new FlagdBackfillSwitch(client);

    @Test
    @DisplayName("플래그가 on이면 백필 허용")
    void enabledWhenFlagOn() {
        stub(success(true));

        assertThat(backfillSwitch.isEnabled()).isTrue();
    }

    @Test
    @DisplayName("플래그가 off면 백필 중단")
    void disabledWhenFlagOff() {
        stub(success(false));

        assertThat(backfillSwitch.isEnabled()).isFalse();
    }

    @Test
    @DisplayName("평가에 실패하면 기본값 on으로 백필 실행")
    void enabledWhenEvaluationFails() {
        // SDK는 실패 시 기본값과 reason ERROR, errorCode를 채워 돌려준다
        stub(failure(ErrorCode.FLAG_NOT_FOUND));

        assertThat(backfillSwitch.isEnabled()).isTrue();
    }

    @Test
    @DisplayName("flagd 연결 전에도 기본값 on으로 백필 실행")
    void enabledWhenProviderNotReady() {
        stub(failure(ErrorCode.PROVIDER_NOT_READY));

        assertThat(backfillSwitch.isEnabled()).isTrue();
    }

    @Test
    @DisplayName("플래그가 DISABLED면 켜진 채로 돌고, 착각하지 않게 경고한다")
    void warnsWhenFlagDisabled() {
        stub(disabled());
        Logger logger = (Logger) LoggerFactory.getLogger(FlagdBackfillSwitch.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();   // 찍힌 로그를 목록으로 모아 줌
        logs.start();
        logger.addAppender(logs);

        try {
            assertThat(backfillSwitch.isEnabled()).isTrue();
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.getFirst().getFormattedMessage()).contains("DISABLED", "기본값(on)");
    }

    @Test
    @DisplayName("플래그 키는 flags.flagd.json과 일치한다")
    void flagKey() {
        assertThat(FlagdBackfillSwitch.FLAG_KEY).isEqualTo("backfill-enabled");
    }

    private void stub(FlagEvaluationDetails<Boolean> details) {
        when(client.getBooleanDetails(FlagdBackfillSwitch.FLAG_KEY, true)).thenReturn(details);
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
