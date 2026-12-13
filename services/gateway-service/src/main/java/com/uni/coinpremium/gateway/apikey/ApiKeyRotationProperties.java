package com.uni.coinpremium.gateway.apikey;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 키 교체(rotate) 시 옛 키를 얼마나 더 살려 둘지
 *
 * @param defaultGrace 요청에 graceSeconds가 없을 때
 * @param maxGrace     요청으로 줄 수 있는 최대값 (옛 키가 너무 오래 살아 있지 않게)
 */
@ConfigurationProperties("gateway.api-key.rotation")
public record ApiKeyRotationProperties(Duration defaultGrace, Duration maxGrace) {
}
