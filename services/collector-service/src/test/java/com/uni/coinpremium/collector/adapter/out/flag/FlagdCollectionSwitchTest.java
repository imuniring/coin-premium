package com.uni.coinpremium.collector.adapter.out.flag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.uni.coinpremium.contract.Exchange;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.ErrorCode;
import dev.openfeature.sdk.FlagEvaluationDetails;
import dev.openfeature.sdk.Reason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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

    private static FlagEvaluationDetails<Boolean> failure(ErrorCode code) {
        return FlagEvaluationDetails.<Boolean>builder()
                .value(true)   // 요청한 기본값
                .reason(Reason.ERROR.toString())
                .errorCode(code)
                .errorMessage("test")
                .build();
    }
}