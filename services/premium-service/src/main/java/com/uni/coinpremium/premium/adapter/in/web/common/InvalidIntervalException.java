package com.uni.coinpremium.premium.adapter.in.web.common;

/**
 * interval 값이 잘못됨 (김프 추이에서만 쓰지만, 처리기와 같이 둬야 common ↔ premium 순환이 안 생김)
 */
public class InvalidIntervalException extends RuntimeException {
    public InvalidIntervalException() {
        super("interval은 1m, 1h, 1d 중 하나여야 합니다.");
    }
}
