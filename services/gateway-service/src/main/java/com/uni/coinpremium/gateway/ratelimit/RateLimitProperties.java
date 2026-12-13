package com.uni.coinpremium.gateway.ratelimit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param clientLimit CLIENT 키 하나가 창 하나 안에 보낼 수 있는 요청 수
 * @param window      창 길이 (그 키의 첫 요청부터 시작)
 */
@ConfigurationProperties("gateway.rate-limit")
public record RateLimitProperties(int clientLimit, Duration window) {
}
