package com.uni.coinpremium.gateway.apikey;

/**
 * 키 관리 API에서 없는 id를 가리킴 → 404 API_KEY_NOT_FOUND
 */
public class ApiKeyNotFoundException extends RuntimeException {

    public ApiKeyNotFoundException(long id) {
        super("id " + id + " 키를 찾을 수 없습니다.");
    }
}
