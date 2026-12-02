package com.uni.coinpremium.premium.application.port.out;

/**
 * 백필 허용 여부 조회 포트 (구현: flagd 등)
 * - 거래소 REST 요청 제한(429)·이상 응답 시 운영자가 백필을 멈출 수 있게
 * - 조회 실패·연결 전 상태를 어떻게 답할지는 구현이 책임진다
 */
public interface BackfillSwitch {

    /** 지금 백필을 실행해도 되는가 */
    boolean isEnabled();
}