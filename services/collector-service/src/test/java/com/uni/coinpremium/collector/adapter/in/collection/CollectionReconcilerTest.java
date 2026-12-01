package com.uni.coinpremium.collector.adapter.in.collection;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.uni.coinpremium.collector.adapter.in.websocket.ExchangeWebSocketClient;
import com.uni.coinpremium.collector.application.port.out.CollectionSwitch;
import com.uni.coinpremium.contract.Exchange;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CollectionReconcilerTest {

    private final ExchangeWebSocketClient upbit = client(Exchange.UPBIT);
    private final ExchangeWebSocketClient binance = client(Exchange.BINANCE);
    private final Map<Exchange, Boolean> flags = new EnumMap<>(Exchange.class);
    private final CollectionSwitch collectionSwitch = flags::get;   // 포트가 메서드 하나라 람다로 가짜 구현

    private CollectionReconciler reconciler;

    @BeforeEach
    void setUp() {
        flags.put(Exchange.UPBIT, true);
        flags.put(Exchange.BINANCE, true);
        reconciler = new CollectionReconciler(List.of(upbit, binance), collectionSwitch);
    }

    @Test
    @DisplayName("리더가 되면 플래그 on인 거래소를 바로 켠다")
    void activatesOnLeaderGranted() {
        reconciler.leaderGranted();

        verify(upbit).activate();
        verify(binance).activate();
    }

    @Test
    @DisplayName("리더여도 플래그 off인 거래소는 켜지 않는다")
    void doesNotActivateWhenFlagOff() {
        flags.put(Exchange.BINANCE, false);

        reconciler.leaderGranted();

        verify(upbit).activate();
        verify(binance, never()).activate();
    }

    @Test
    @DisplayName("수집 중에 플래그를 끄면 다음 확인 때 끈다")
    void deactivatesWhenFlagTurnedOff() {
        reconciler.leaderGranted();
        when(upbit.isActive()).thenReturn(true);
        when(binance.isActive()).thenReturn(true);
        flags.put(Exchange.UPBIT, false);

        reconciler.reconcile();   // 주기 실행

        verify(upbit).deactivate();
        verify(binance, never()).deactivate();
    }

    @Test
    @DisplayName("리더를 잃으면 주기를 기다리지 않고 바로 끈다")
    void deactivatesImmediatelyOnLeaderRevoked() {
        reconciler.leaderGranted();
        when(upbit.isActive()).thenReturn(true);
        when(binance.isActive()).thenReturn(true);

        reconciler.leaderRevoked();

        verify(upbit).deactivate();
        verify(binance).deactivate();
    }

    @Test
    @DisplayName("리더가 아니면 플래그가 on이어도 켜지 않는다")
    void doesNotActivateWhenNotLeader() {
        reconciler.reconcile();

        verify(upbit, never()).activate();
        verify(binance, never()).activate();
    }

    @Test
    @DisplayName("이미 원하는 상태면 아무것도 하지 않는다")
    void doesNothingWhenAlreadyInDesiredState() {
        when(upbit.isActive()).thenReturn(true);
        when(binance.isActive()).thenReturn(true);
        reconciler.leaderGranted();

        verify(upbit, never()).activate();
        verify(upbit, never()).deactivate();
    }

    @Test
    @DisplayName("한 거래소에서 실패해도 다른 거래소는 계속 맞춘다")
    void continuesWhenOneClientFails() {
        doThrow(new IllegalStateException("boom")).when(upbit).activate();

        reconciler.leaderGranted();

        verify(binance).activate();
    }

    private static ExchangeWebSocketClient client(Exchange exchange) {
        ExchangeWebSocketClient client = mock(ExchangeWebSocketClient.class);
        when(client.exchange()).thenReturn(exchange);
        return client;   // isActive()는 따로 정하지 않으면 false
    }
}
