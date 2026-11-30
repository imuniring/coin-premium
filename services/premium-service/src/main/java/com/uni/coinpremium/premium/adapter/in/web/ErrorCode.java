package com.uni.coinpremium.premium.adapter.in.web;

import org.springframework.http.HttpStatus;

import java.net.URI;

/**
 * API 에러 코드 (클라이언트는 code로 분기, 문구는 바뀔 수 있음)
 */
public enum ErrorCode {

    INVALID_SYMBOL(HttpStatus.BAD_REQUEST),
    INVALID_INTERVAL(HttpStatus.BAD_REQUEST),
    INVALID_RANGE(HttpStatus.BAD_REQUEST),
    INVALID_PARAMETER(HttpStatus.BAD_REQUEST),
    UNSUPPORTED_SYMBOL(HttpStatus.NOT_FOUND),
    MARKET_DATA_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE),
    MARKET_DATA_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),   // 시세 저장소 일시 장애
    HISTORY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE);       // 이력 저장소 일시 장애

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}