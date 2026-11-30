package com.uni.coinpremium.collector.adapter.out.koreaexim;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 수출입은행 환율 API 설정
 * @param connectTimeout 연결 맺기 대기
 * @param requestTimeout 응답 대기 (넘기면 HttpTimeoutException → 재시도 대상)
 */
@ConfigurationProperties(prefix = "exchange.koreaexim")
public record KoreaEximProperties(
        String url,
        String apiKey,
        @DefaultValue("3s") Duration connectTimeout,
        @DefaultValue("5s") Duration requestTimeout
) {

    // record의 기본 toString은 모든 필드를 출력함 → 키가 로그에 찍히지 않게 덮어씀
    @Override
    public String toString() {
        return "KoreaEximProperties[url=" + url + ", apiKey=****"
                + ", connectTimeout=" + connectTimeout + ", requestTimeout=" + requestTimeout + "]";
    }
}