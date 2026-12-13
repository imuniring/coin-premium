package com.uni.coinpremium.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 역할 기반 인가: /admin/** 는 ADMIN만
 * - 키 관리 API는 다음 단계라 /admin/** 에 아직 아무것도 없다
 *   → ADMIN이면 규칙을 통과해 404(없는 경로), CLIENT면 규칙에서 막혀 403
 */
@Import({TestcontainersConfig.class, TestApiKeys.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthorizationTest {

    private static final FakePremium premium = startPremium();

    @DynamicPropertySource
    static void premiumUrl(DynamicPropertyRegistry registry) {
        registry.add("gateway.premium-url", premium::url);
    }

    @AfterAll
    static void stopPremium() {
        premium.stop();
    }

    @LocalServerPort
    int port;

    @Autowired
    TestApiKeys keys;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("CLIENT 키로 /admin 은 403 ACCESS_DENIED (problem+json, 요청 ID, WWW-Authenticate 없음)")
    void clientIsForbiddenOnAdmin() throws Exception {
        HttpResponse<String> response = get("/admin/api-keys", keys.issueActive());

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
        HttpResponse<String> response = get("/admin/api-keys", null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("API_KEY_MISSING");
    }

    @Test
    @DisplayName("ADMIN 키는 /admin 규칙을 통과한다 (아직 API가 없어 404)")
    void adminPassesAdminRule() throws Exception {
        assertThat(get("/admin/api-keys", keys.issueAdmin()).statusCode()).isEqualTo(404);
    }

    @Test
    @DisplayName("ADMIN 키도 /v1 조회는 통과한다")
    void adminCanReadV1() throws Exception {
        assertThat(get("/v1/coins", keys.issueAdmin()).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> get(String path, String apiKey) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (apiKey != null) {
            request.header("X-API-Key", apiKey);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static FakePremium startPremium() {
        try {
            return new FakePremium();
        } catch (IOException e) {
            throw new IllegalStateException("가짜 premium 기동 실패", e);
        }
    }
}