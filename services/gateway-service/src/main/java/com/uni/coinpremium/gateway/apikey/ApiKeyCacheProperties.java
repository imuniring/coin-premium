package com.uni.coinpremium.gateway.apikey;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param cacheTtl     조회 결과를 기억하는 시간 (= 폐기 반영이 늦어질 수 있는 최대 시간)
 * @param cacheMaxSize 기억하는 최대 건수
 */
@ConfigurationProperties("gateway.api-key")
public record ApiKeyCacheProperties(Duration cacheTtl, long cacheMaxSize) {
}
