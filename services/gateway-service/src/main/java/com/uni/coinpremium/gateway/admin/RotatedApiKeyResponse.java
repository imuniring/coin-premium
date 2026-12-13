package com.uni.coinpremium.gateway.admin;

import com.uni.coinpremium.gateway.apikey.ApiKeyService.RotatedApiKey;
import java.time.Instant;

/**
 * 교체 응답: 새 키(원문 한 번)와 옛 키의 바뀐 상태(언제 만료되는지)
 */
public record RotatedApiKeyResponse(IssuedApiKeyResponse newKey, ApiKeyResponse oldKey) {

    static RotatedApiKeyResponse of(RotatedApiKey rotated, Instant now) {
        return new RotatedApiKeyResponse(
                IssuedApiKeyResponse.of(rotated.newKey()),
                ApiKeyResponse.of(rotated.oldKey(), now));
    }
}
