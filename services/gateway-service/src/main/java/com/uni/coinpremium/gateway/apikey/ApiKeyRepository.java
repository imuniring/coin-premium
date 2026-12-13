package com.uni.coinpremium.gateway.apikey;

import static com.uni.coinpremium.gateway.jooq.Tables.API_KEY;

import com.uni.coinpremium.gateway.apikey.ApiKeys.IssuedKey;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Record7;
import org.jooq.SelectJoinStep;
import org.springframework.stereotype.Repository;

/**
 * api_key 테이블 읽기·쓰기 (jOOQ)
 * - 저장: 원문은 받지도 않고 지문(hash)과 표시용 앞부분(prefix)만 저장
 * - 조회: 요청에서 받은 키의 지문으로 찾는다 (원문으로 찾는 메서드는 없음)
 * - 시각은 UTC로 저장 (premium과 같은 규칙)
 */
@Repository
public class ApiKeyRepository {

    private final DSLContext dsl;

    public ApiKeyRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public ApiKey save(IssuedKey key, String name, ApiKeyRole role, Instant expiresAt, Instant now) {
        long id = dsl.insertInto(API_KEY)
                .set(API_KEY.KEY_PREFIX, key.prefix())
                .set(API_KEY.KEY_HASH, key.hash())
                .set(API_KEY.NAME, name)
                .set(API_KEY.ROLE, role.name())
                .set(API_KEY.CREATED_AT, utc(now))
                .set(API_KEY.EXPIRES_AT, expiresAt == null ? null : utc(expiresAt))
                .returning(API_KEY.ID)
                .fetchOne(API_KEY.ID);
        return new ApiKey(id, key.prefix(), name, role, now, expiresAt, null);
    }

    public Optional<ApiKey> findByHash(String hash) {
        return selectKey()
                .where(API_KEY.KEY_HASH.eq(hash))   // key_hash에 UNIQUE 인덱스 → 한 건을 바로 찾음
                .fetchOptional(ApiKeyRepository::toApiKey);
    }

    public Optional<ApiKey> findById(long id) {
        return selectKey()
                .where(API_KEY.ID.eq(id))
                .fetchOptional(ApiKeyRepository::toApiKey);
    }

    /** 지금 쓸 수 있는 ADMIN 키가 하나라도 있나 (첫 ADMIN 등록 판단용) */
    public boolean hasActiveAdmin(Instant now) {
        return dsl.fetchExists(dsl.selectOne()
                .from(API_KEY)
                .where(API_KEY.ROLE.eq(ApiKeyRole.ADMIN.name()))
                .and(API_KEY.REVOKED_AT.isNull())
                .and(API_KEY.EXPIRES_AT.isNull().or(API_KEY.EXPIRES_AT.gt(utc(now)))));
    }

    /** 폐기 시각 기록 (이미 폐기된 키는 처음 시각을 유지) */
    public void revoke(long id, Instant now) {
        dsl.update(API_KEY)
                .set(API_KEY.REVOKED_AT, utc(now))
                .where(API_KEY.ID.eq(id))
                .and(API_KEY.REVOKED_AT.isNull())
                .execute();
    }

    /** 만료 시각 바꾸기 (교체 시 옛 키에 유예 끝 시각을 건다) */
    public void expireAt(long id, Instant expiresAt) {
        dsl.update(API_KEY)
                .set(API_KEY.EXPIRES_AT, utc(expiresAt))
                .where(API_KEY.ID.eq(id))
                .execute();
    }

    /** 키 관리 목록용: 발급 순서대로 전부 (키 개수가 많지 않은 내부 관리 API라 페이지 나누기는 하지 않음) */
    public List<ApiKey> findAll() {
        return selectKey()
                .orderBy(API_KEY.ID)
                .fetch(ApiKeyRepository::toApiKey);
    }

    // 지문(key_hash)은 고르지 않는다: 조회 조건으로만 쓰고 바깥으로 꺼내지 않음
    private SelectJoinStep<Record7<Long, String, String, String, LocalDateTime, LocalDateTime, LocalDateTime>> selectKey() {
        return dsl.select(API_KEY.ID, API_KEY.KEY_PREFIX, API_KEY.NAME, API_KEY.ROLE,
                        API_KEY.CREATED_AT, API_KEY.EXPIRES_AT, API_KEY.REVOKED_AT)
                .from(API_KEY);
    }

    private static ApiKey toApiKey(Record r) {
        return new ApiKey(
                r.get(API_KEY.ID),
                r.get(API_KEY.KEY_PREFIX),
                r.get(API_KEY.NAME),
                ApiKeyRole.valueOf(r.get(API_KEY.ROLE)),
                instant(r.get(API_KEY.CREATED_AT)),
                instant(r.get(API_KEY.EXPIRES_AT)),
                instant(r.get(API_KEY.REVOKED_AT)));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }
}
