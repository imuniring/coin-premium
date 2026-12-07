package com.uni.coinpremium.gateway.security;

import com.uni.coinpremium.gateway.apikey.ApiKey;
import com.uni.coinpremium.gateway.apikey.ApiKeyRole;

/**
 * 인증을 통과한 "요청 보낸 사람" 정보 (SecurityContext에 이번 요청 동안 보관)
 * 원문 키·지문은 넣지 않는다. 뒤쪽(인가, 요청 수 제한)은 id·role로 판단한다.
 */
public record ApiKeyPrincipal(long id, String prefix, String name, ApiKeyRole role) {

    static ApiKeyPrincipal from(ApiKey key) {
        return new ApiKeyPrincipal(key.id(), key.prefix(), key.name(), key.role());
    }
}
