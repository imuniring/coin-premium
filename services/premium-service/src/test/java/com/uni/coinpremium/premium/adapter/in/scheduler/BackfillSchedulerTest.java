package com.uni.coinpremium.premium.adapter.in.scheduler;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.uni.coinpremium.premium.application.service.BackfillResult;
import com.uni.coinpremium.premium.application.service.BackfillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BackfillSchedulerTest {

    private final BackfillService backfillService = mock(BackfillService.class);
    private boolean enabled = true;
    private final BackfillScheduler scheduler =
            new BackfillScheduler(backfillService, () -> enabled);   // 포트가 메서드 하나라 람다로 가짜 구현

    @BeforeEach
    void setUp() {
        when(backfillService.backfillRecent()).thenReturn(BackfillResult.EMPTY);
    }

    @Test
    @DisplayName("플래그가 on이면 백필을 실행한다")
    void runsWhenEnabled() {
        scheduler.run();

        verify(backfillService).backfillRecent();
    }

    @Test
    @DisplayName("플래그가 off면 백필을 실행하지 않는다")
    void skipsWhenDisabled() {
        enabled = false;

        scheduler.run();

        verify(backfillService, never()).backfillRecent();
    }

    @Test
    @DisplayName("다시 켜면 다음 회차부터 실행한다")
    void resumesWhenEnabledAgain() {
        enabled = false;
        scheduler.run();
        enabled = true;

        scheduler.run();

        verify(backfillService).backfillRecent();   // 두 회차 중 켜진 회차에서만 한 번
    }
}