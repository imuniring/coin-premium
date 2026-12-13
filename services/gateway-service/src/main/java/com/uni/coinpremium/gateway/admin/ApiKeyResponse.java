package com.uni.coinpremium.gateway.admin;

import com.uni.coinpremium.gateway.apikey.ApiKey;
import com.uni.coinpremium.gateway.apikey.ApiKeyRole;
import java.time.Instant;

/**
 * 목록의 한 줄: 사람이 알아보는 정보(prefix, name)와 상태만. 지문·원문 칸은 아예 없다
 *
 * @param status 응답을 만든 순간 기준 (ACTIVE / EXPIRED / REVOKED)
 */
public record ApiKeyResponse(
        long id,
        String prefix,
        String name,
        ApiKeyRole role,
        ApiKey.Status status,
        Instant createdAt,
        Instant expiresAt,
        Instant revokedAt) {

    static ApiKeyResponse of(ApiKey key, Instant now) {
        return new ApiKeyResponse(key.id(), key.prefix(), key.name(), key.role(), key.statusAt(now),
                key.createdAt(), key.expiresAt(), key.revokedAt());
    }
}
