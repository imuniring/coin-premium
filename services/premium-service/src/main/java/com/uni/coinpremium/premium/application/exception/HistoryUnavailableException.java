package com.uni.coinpremium.premium.application.exception;

/**
 * 이력 저장소에 일시적으로 접근할 수 없음 (DB 연결 실패·응답 시간 초과)
 * - 실시간 시세 저장소 장애(MarketDataUnavailableException)와 구분
 */
public class HistoryUnavailableException extends RuntimeException {

    public HistoryUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}