package com.uni.coinpremium.gateway;

import static com.uni.coinpremium.gateway.jooq.Tables.API_KEY;

import com.uni.coinpremium.gateway.apikey.ApiKeyRepository;
import com.uni.coinpremium.gateway.apikey.ApiKeyRole;
import com.uni.coinpremium.gateway.apikey.ApiKeys;
import com.uni.coinpremium.gateway.apikey.ApiKeys.IssuedKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.jooq.DSLContext;
import org.springframework.boot.test.context.TestComponent;

/**
 * 테스트용 키 발급 도우미 (준비 단계를 짧게 하려고 발급 API 대신 저장소로 직접 넣는다)
 * 모든 메서드는 원문을 돌려준다: 테스트가 클라이언트 역할로 헤더에 넣을 값
 */
@TestComponent
public class TestApiKeys {

    private final ApiKeyRepository repository;
    private final DSLContext dsl;
    private final Clock clock;

    public TestApiKeys(ApiKeyRepository repository, DSLContext dsl, Clock clock) {
        this.repository = repository;
        this.dsl = dsl;
        this.clock = clock;
    }

    public String issueActive() {
        return issueActive(ApiKeyRole.CLIENT);
    }

    public String issueAdmin() {
        return issueActive(ApiKeyRole.ADMIN);
    }

    public String issueActive(ApiKeyRole role) {
        return issue(null, role).raw();
    }

    public String issueExpired() {
        return issue(clock.instant().minus(Duration.ofHours(1)), ApiKeyRole.CLIENT).raw();
    }

    public String issueRevoked() {
        IssuedKey key = issue(null, ApiKeyRole.CLIENT);
        dsl.update(API_KEY)
                .set(API_KEY.REVOKED_AT, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .where(API_KEY.KEY_HASH.eq(key.hash()))
                .execute();
        return key.raw();
    }

    private IssuedKey issue(Instant expiresAt, ApiKeyRole role) {
        IssuedKey key = ApiKeys.generate();
        Instant createdAt = clock.instant().minus(Duration.ofHours(2));
        repository.save(key, "테스트 " + role.name(), role, expiresAt, createdAt);
        return key;
    }
}