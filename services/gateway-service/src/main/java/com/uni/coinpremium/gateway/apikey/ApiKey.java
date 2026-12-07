package com.uni.coinpremium.gateway.apikey;

import java.time.Instant;

/**
 * DB에 저장된 API Key 한 건 (원문은 없음)
 *
 * @param expiresAt 만료 시각, null이면 무기한
 * @param revokedAt 폐기 시각, null이면 폐기 안 됨
 */
public record ApiKey(
        long id,
        String prefix,
        String name,
        ApiKeyRole role,
        Instant createdAt,
        Instant expiresAt,
        Instant revokedAt) {

    /** 지금 이 키를 쓸 수 있는 상태인가 */
    public Status statusAt(Instant now) {
        if (revokedAt != null) {
            return Status.REVOKED;   // 폐기가 만료보다 우선 (둘 다면 "폐기됨"이 더 정확한 이유)
        }
        if (expiresAt != null && !now.isBefore(expiresAt)) {
            return Status.EXPIRED;   // 만료 시각 "포함"부터 만료
        }
        return Status.ACTIVE;
    }

    public enum Status {
        ACTIVE,
        EXPIRED,
        REVOKED
    }
}
