package com.uni.coinpremium.gateway.apikey;

import static com.uni.coinpremium.gateway.jooq.Tables.API_KEY;
import static org.assertj.core.api.Assertions.assertThat;

import com.uni.coinpremium.gateway.TestcontainersConfig;
import com.uni.coinpremium.gateway.apikey.ApiKeys.IssuedKey;
import java.time.Instant;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(TestcontainersConfig.class)
class ApiKeyRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    @Autowired
    ApiKeyRepository repository;

    @Autowired
    DSLContext dsl;

    @BeforeEach
    void cleanUp() {
        dsl.deleteFrom(API_KEY).execute();
    }

    @Test
    @DisplayName("저장한 키를 원문의 지문으로 다시 찾을 수 있다")
    void saveAndFindByHash() {
        IssuedKey issued = ApiKeys.generate();
        Instant expiresAt = NOW.plusSeconds(86_400);
        repository.save(issued, "모바일 앱", ApiKeyRole.CLIENT, expiresAt, NOW);

        // 요청이 왔을 때와 똑같이: 받은 원문 → 지문 → 조회
        ApiKey found = repository.findByHash(ApiKeys.hash(issued.raw())).orElseThrow();

        assertThat(found.prefix()).isEqualTo(issued.prefix());
        assertThat(found.name()).isEqualTo("모바일 앱");
        assertThat(found.role()).isEqualTo(ApiKeyRole.CLIENT);
        assertThat(found.createdAt()).isEqualTo(NOW);
        assertThat(found.expiresAt()).isEqualTo(expiresAt);
        assertThat(found.revokedAt()).isNull();
    }

    @Test
    @DisplayName("DB 어느 칸에도 키 원문이 남지 않는다")
    void rawKeyIsNotStored() {
        IssuedKey issued = ApiKeys.generate();
        repository.save(issued, "모바일 앱", ApiKeyRole.CLIENT, null, NOW);

        Record row = dsl.selectFrom(API_KEY).fetchOne();
        for (Object value : row.intoArray()) {
            assertThat(String.valueOf(value)).isNotEqualTo(issued.raw());
        }
        assertThat(row.get(API_KEY.KEY_HASH)).isEqualTo(issued.hash());
    }

    @Test
    @DisplayName("없는 지문, 또는 지문의 지문으로는 찾을 수 없다")
    void unknownHashIsEmpty() {
        IssuedKey issued = ApiKeys.generate();
        repository.save(issued, "모바일 앱", ApiKeyRole.CLIENT, null, NOW);

        assertThat(repository.findByHash(ApiKeys.hash(ApiKeys.generate().raw()))).isEmpty();
        // 도둑이 DB의 지문을 키 자리에 넣은 경우: gateway는 지문을 한 번 더 뜨므로 못 찾음
        assertThat(repository.findByHash(ApiKeys.hash(issued.hash()))).isEmpty();
    }
}
