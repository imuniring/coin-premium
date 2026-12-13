package com.uni.coinpremium.gateway.apikey;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 첫 ADMIN 키 (닭과 달걀): 키 관리 API는 ADMIN 키가 있어야 쓸 수 있으므로 첫 한 개는 API 밖에서 만든다
 *
 * @param adminKey  사람이 직접 만든 원문 (GATEWAY_BOOTSTRAP_ADMIN_KEY). 비어 있으면 아무것도 안 함
 * @param adminName 목록에 보일 이름
 */
@ConfigurationProperties("gateway.api-key.bootstrap")
public record AdminKeyBootstrapProperties(String adminKey, String adminName) {

    public boolean enabled() {
        return adminKey != null && !adminKey.isBlank();
    }

    @Override
    public String toString() {
        return "AdminKeyBootstrapProperties[enabled=" + enabled() + ", adminName=" + adminName + "]";   // 원문 숨김
    }
}
