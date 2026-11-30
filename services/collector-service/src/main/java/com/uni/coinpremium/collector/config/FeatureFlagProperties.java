package com.uni.coinpremium.collector.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Objects;

/**
 * Feature Flag 서버(flagd) 연결 정보
 * - 설정 누락은 배포 실수이므로 기동 시점에 실패시킨다 (flagd 장애와 달리 조용히 넘어가면 안 됨)
 *
 * @param host flagd 주소
 * @param port flagd 동기화 포트 (IN_PROCESS 방식은 8015)
 */
@ConfigurationProperties(prefix = "feature-flag")
public record FeatureFlagProperties(String host, int port) {

    public FeatureFlagProperties {
        Objects.requireNonNull(host, "feature-flag.host 설정이 없음");
        if (host.isBlank()) {
            throw new IllegalArgumentException("feature-flag.host가 비어 있음");
        }
        if (port <= 0) {
            throw new IllegalArgumentException("feature-flag.port는 양수여야 함: " + port);
        }
    }
}