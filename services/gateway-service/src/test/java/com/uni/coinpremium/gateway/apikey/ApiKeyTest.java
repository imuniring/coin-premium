package com.uni.coinpremium.gateway.apikey;

import static org.assertj.core.api.Assertions.assertThat;

import com.uni.coinpremium.gateway.apikey.ApiKey.Status;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ApiKeyTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    @Test
    @DisplayName("만료·폐기가 없으면 ACTIVE")
    void active() {
        assertThat(key(null, null).statusAt(NOW)).isEqualTo(Status.ACTIVE);
    }

    @Test
    @DisplayName("만료 시각 전이면 ACTIVE, 만료 시각 정각부터 EXPIRED")
    void expiresAtBoundary() {
        Instant expiresAt = NOW.plusSeconds(60);

        assertThat(key(expiresAt, null).statusAt(NOW)).isEqualTo(Status.ACTIVE);
        assertThat(key(expiresAt, null).statusAt(expiresAt)).isEqualTo(Status.EXPIRED);
    }

    @Test
    @DisplayName("폐기된 키는 만료 여부와 상관없이 REVOKED")
    void revokedWins() {
        Instant past = NOW.minusSeconds(60);

        assertThat(key(null, past).statusAt(NOW)).isEqualTo(Status.REVOKED);
        assertThat(key(past, past).statusAt(NOW)).isEqualTo(Status.REVOKED);
    }

    private static ApiKey key(Instant expiresAt, Instant revokedAt) {
        return new ApiKey(1L, "cp_live_abcd1234", "테스트", ApiKeyRole.CLIENT,
                NOW.minusSeconds(3600), expiresAt, revokedAt);
    }
}
