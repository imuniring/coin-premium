package com.uni.coinpremium.gateway.web;

import org.springframework.http.HttpStatus;

/**
 * gateway가 직접 만드는 에러 코드 (클라이언트는 code로 분기, 문구는 바뀔 수 있음)
 * premium이 만든 에러(400, 404, 503 등)는 gateway가 손대지 않고 그대로 전달한다.
 */
public enum ErrorCode {

    INVALID_REQUEST(HttpStatus.BAD_REQUEST),        // 400: 키 관리 API 요청 값 오류 (이름 없음, JSON 형식 등)
    API_KEY_MISSING(HttpStatus.UNAUTHORIZED),       // 401: X-API-Key 헤더 없음
    API_KEY_INVALID(HttpStatus.UNAUTHORIZED),       // 401: 형식 오류·등록 안 됨·만료·폐기 (이유는 로그에만)
    ACCESS_DENIED(HttpStatus.FORBIDDEN),            // 403: 키는 유효하지만 이 경로를 쓸 역할이 아 (CLIENT로 /admin)
    API_KEY_NOT_FOUND(HttpStatus.NOT_FOUND),        // 404: 키 관리 API에서 없는 id
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),     // 429: 이 키의 이번 창 한도를 다 씀 (Retry-After 초 뒤에 다시)
    UPSTREAM_UNAVAILABLE(HttpStatus.BAD_GATEWAY),   // 502: premium에 연결 자체가 안 됨 (꺼짐, 포트 닫힘)
    UPSTREAM_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT),   // 504: 정해진 시간 안에 연결·응답이 오지 않음
    AUTH_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE);   // 503: 키 저장소(DB)를 조회할 수 없어 키를 확인 못 함 (키가 틀렸다는 뜻 아님)

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
