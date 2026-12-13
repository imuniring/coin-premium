package com.uni.coinpremium.gateway.apikey;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 지문 → API Key 조회, 결과를 잠깐 기억한다 (요청마다 DB를 보지 않기 위해)
 *
 * - 기억하는 것: "지문 → 키 정보" 또는 "지문 → 없음"
 *   없음도 기억해야 아무 키나 마구 보내는 요청이 매번 DB까지 가지 않는다
 * - 만료는 기억한 키 정보의 expiresAt으로 요청마다 다시 판단하므로 늦어지지 않는다
 * - 폐기(revoked_at)는 DB가 바뀌는 일이라, 기억이 남아 있는 동안(최대 cache-ttl) 반영이 늦어진다
 * - DB 조회가 예외로 끝나면 기억하지 않는다 (다음 요청에서 다시 시도)
 */
@Component
public class ApiKeyLookup {

    private final ApiKeyRepository repository;
    private final Cache<String, Optional<ApiKey>> cache;

    @Autowired
    public ApiKeyLookup(ApiKeyRepository repository, ApiKeyCacheProperties properties) {
        this(repository, properties, Ticker.systemTicker());
    }

    /** 테스트용: 시간을 마음대로 흘려보낼 수 있는 시계(Ticker)를 넣는다 */
    ApiKeyLookup(ApiKeyRepository repository, ApiKeyCacheProperties properties, Ticker ticker) {
        this.repository = repository;
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(properties.cacheTtl())     // 기억한 지 N초가 지나면 버림 → 다음 요청에서 DB를 다시 봄
                .maximumSize(properties.cacheMaxSize())      // 무작위 키가 쏟아져도 메모리가 끝없이 늘지 않게
                .ticker(ticker)
                .build();
    }

    /**
     * id로 기억 지우기 (폐기·교체 직후). 수첩은 지문으로 찾게 돼 있어서, 적힌 줄을 훑어 id가 같은 줄을 지운다
     * 최대 cache-max-size 건이라 관리 API에서 가끔 부르는 정도는 부담 없음
     */
    public void evict(long id) {
        cache.asMap().values().removeIf(found -> found.map(key -> key.id() == id).orElse(false));
    }

    public Optional<ApiKey> findByHash(String hash) {
        // 기억에 있으면 그대로, 없으면 DB를 보고 기억해 둠 (같은 지문으로 동시에 와도 DB는 한 번만)
        return cache.get(hash, repository::findByHash);
    }
}
