package com.uni.coinpremium.gateway.apikey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * DB 대신 가짜 저장소(mock)를 두고 "DB를 몇 번 봤나"를 센다.
 * 시간은 가짜 시계(Ticker)로 원하는 만큼 흘려보낸다.
 */
class ApiKeyLookupTest {

    private static final Duration TTL = Duration.ofSeconds(30);
    private static final String HASH = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final ApiKeyRepository repository = mock(ApiKeyRepository.class);
    private final AtomicLong nanos = new AtomicLong();
    private final Ticker ticker = nanos::get;   // 가짜 시계: nanos 값을 바꾸면 시간이 흐른 것처럼 보임
    private final ApiKeyLookup lookup =
            new ApiKeyLookup(repository, new ApiKeyCacheProperties(TTL, 100), ticker);

    @Test
    @DisplayName("TTL 안에서는 같은 지문을 다시 물어도 DB를 보지 않는다")
    void secondLookupUsesCache() {
        when(repository.findByHash(HASH)).thenReturn(Optional.of(active()));

        lookup.findByHash(HASH);
        lookup.findByHash(HASH);
        lookup.findByHash(HASH);

        verify(repository, times(1)).findByHash(HASH);
    }

    @Test
    @DisplayName("TTL이 지나면 DB를 다시 본다 → 그사이 폐기된 키는 이때 반영된다")
    void afterTtlReadsDbAgain() {
        when(repository.findByHash(HASH))
                .thenReturn(Optional.of(active()))       // 첫 조회: 사용 가능
                .thenReturn(Optional.of(revoked()));     // 그사이 관리자가 폐기함

        assertThat(lookup.findByHash(HASH).orElseThrow().revokedAt()).isNull();

        advance(TTL.minusSeconds(1));   // 29초 뒤: 아직 기억 → 폐기가 보이지 않음 (한계)
        assertThat(lookup.findByHash(HASH).orElseThrow().revokedAt()).isNull();

        advance(Duration.ofSeconds(1)); // 30초 뒤: 기억을 버리고 DB를 다시 봄 → 폐기 반영
        assertThat(lookup.findByHash(HASH).orElseThrow().revokedAt()).isNotNull();
        verify(repository, times(2)).findByHash(HASH);
    }

    @Test
    @DisplayName("'없음'도 기억한다 (아무 키나 마구 보내도 매번 DB까지 가지 않게)")
    void cachesNotFound() {
        when(repository.findByHash(HASH)).thenReturn(Optional.empty());

        assertThat(lookup.findByHash(HASH)).isEmpty();
        assertThat(lookup.findByHash(HASH)).isEmpty();

        verify(repository, times(1)).findByHash(HASH);
    }

    @Test
    @DisplayName("DB 조회가 실패하면 기억하지 않고, 다음 요청에서 다시 DB를 본다")
    void doesNotCacheFailure() {
        when(repository.findByHash(HASH))
                .thenThrow(new IllegalStateException("DB 연결 실패"))
                .thenReturn(Optional.of(active()));

        assertThatThrownBy(() -> lookup.findByHash(HASH)).isInstanceOf(IllegalStateException.class);
        assertThat(lookup.findByHash(HASH)).isPresent();
        verify(repository, times(2)).findByHash(HASH);
    }

    private void advance(Duration duration) {
        nanos.addAndGet(duration.toNanos());
    }

    private static ApiKey active() {
        return new ApiKey(1L, "cp_live_abcd1234", "테스트", ApiKeyRole.CLIENT, NOW, null, null);
    }

    private static ApiKey revoked() {
        return new ApiKey(1L, "cp_live_abcd1234", "테스트", ApiKeyRole.CLIENT, NOW, null, NOW.plusSeconds(10));
    }
}
