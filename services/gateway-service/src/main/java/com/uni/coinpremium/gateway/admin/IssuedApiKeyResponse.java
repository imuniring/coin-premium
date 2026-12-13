package com.uni.coinpremium.gateway.admin;

import com.uni.coinpremium.gateway.apikey.ApiKey;
import com.uni.coinpremium.gateway.apikey.ApiKeyRole;
import com.uni.coinpremium.gateway.apikey.ApiKeyService.IssuedApiKey;
import java.time.Instant;

/**
 * 발급 응답: 원문(key)이 들어 있는 유일한 응답. 다시 받을 방법이 없으므로 클라이언트가 바로 보관해야 한다
 */
public record IssuedApiKeyResponse(
        long id,
        String key,
        String prefix,
        String name,
        ApiKeyRole role,
        Instant createdAt,
        Instant expiresAt) {

    static IssuedApiKeyResponse of(IssuedApiKey issued) {
        ApiKey key = issued.key();
        return new IssuedApiKeyResponse(key.id(), issued.raw(), key.prefix(), key.name(), key.role(),
                key.createdAt(), key.expiresAt());
    }

    @Override
    public String toString() {
        return "IssuedApiKeyResponse[id=" + id + ", prefix=" + prefix + "]";
    }
}
