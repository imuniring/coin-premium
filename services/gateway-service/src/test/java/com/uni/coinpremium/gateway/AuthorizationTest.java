package com.uni.coinpremium.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 역할 기반 인가: /admin/** 는 ADMIN만 (CLIENT면 403, 키 없으면 401)
 */
@Import({TestcontainersConfig.class, TestApiKeys.class, GatewayClient.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthorizationTest {

    private static final FakePremium premium = FakePremium.start();

    @DynamicPropertySource
    static void premiumUrl(DynamicPropertyRegistry registry) {
        registry.add("gateway.premium-url", premium::url);
    }

    @AfterAll
    static void stopPremium() {
        premium.stop();
    }

    @Autowired
    GatewayClient gateway;

    @Autowired
    TestApiKeys keys;

    @Test
    @DisplayName("CLIENT 키로 /admin 은 403 ACCESS_DENIED (problem+json, 요청 ID, WWW-Authenticate 없음)")
    void clientIsForbiddenOnAdmin() throws Exception {
        HttpResponse<String> response = gateway.get("/admin/api-keys", keys.issueActive());

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("ACCESS_DENIED");
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.headers().allValues("X-Request-Id")).hasSize(1);
        assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
    }

    @Test
    @DisplayName("키 없이 /admin 은 403이 아니라 401 API_KEY_MISSING (누군지 모르면 먼저 인증)")
    void anonymousIsUnauthorizedOnAdmin() throws Exception {
        HttpResponse<String> response = gateway.get("/admin/api-keys", null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("API_KEY_MISSING");
    }

    @Test
    @DisplayName("ADMIN 키는 /admin 규칙을 통과한다")
    void adminPassesAdminRule() throws Exception {
        assertThat(gateway.get("/admin/api-keys", keys.issueAdmin()).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("ADMIN 키도 /v1 조회는 통과한다")
    void adminCanReadV1() throws Exception {
        assertThat(gateway.get("/v1/coins", keys.issueAdmin()).statusCode()).isEqualTo(200);
    }
}
