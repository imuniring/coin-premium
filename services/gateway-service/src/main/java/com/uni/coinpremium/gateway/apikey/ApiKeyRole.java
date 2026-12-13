package com.uni.coinpremium.gateway.apikey;

/**
 * API Key의 역할 (인가 판단에 사용: SecurityConfig의 경로 규칙)
 */
public enum ApiKeyRole {
    CLIENT,   // 조회 API(/v1/**)만
    ADMIN     // 키 관리 API까지
}
