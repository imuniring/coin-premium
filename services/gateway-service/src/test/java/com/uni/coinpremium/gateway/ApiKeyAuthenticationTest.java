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
 * API Key 인증: 실제 gateway + MariaDB(Testcontainers) + 가짜 premium
 */
@Import({TestcontainersConfig.class, TestApiKeys.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiKeyAuthenticationTest {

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
    @DisplayName("유효한 키는 통과하고, 키 원문은 premium까지 넘어가지 않는다")
    void validKeyPasses() throws Exception {
        HttpResponse<String> response = get("/v1/coins", keys.issueActive());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(premium.lastApiKey()).isNull();   // RemoveRequestHeader=X-API-Key
    }

    @Test
    @DisplayName("키가 없으면 401 API_KEY_MISSING (problem+json, WWW-Authenticate, 요청 ID)")
    void missingKeyIs401() throws Exception {
        HttpResponse<String> response = get("/v1/coins", null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("API_KEY_MISSING");
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.headers().firstValue("WWW-Authenticate")).contains("ApiKey header=\"X-API-Key\"");
        assertThat(response.headers().allValues("X-Request-Id")).hasSize(1);   // 정문에서 막혀도 번호는 붙음
    }

    @Test
    @DisplayName("형식이 틀린 키는 401 API_KEY_INVALID")
    void malformedKeyIs401() throws Exception {
        assertInvalid(get("/v1/coins", "hello"));
    }

    @Test
    @DisplayName("형식은 맞지만 등록되지 않은 키는 401 API_KEY_INVALID")
    void unknownKeyIs401() throws Exception {
        assertInvalid(get("/v1/coins", "cp_live_" + "a".repeat(43)));
    }

    @Test
    @DisplayName("만료된 키는 401 API_KEY_INVALID")
    void expiredKeyIs401() throws Exception {
        assertInvalid(get("/v1/coins", keys.issueExpired()));
    }

    @Test
    @DisplayName("폐기된 키는 401 API_KEY_INVALID")
    void revokedKeyIs401() throws Exception {
        assertInvalid(get("/v1/coins", keys.issueRevoked()));
    }

    @Test
    @DisplayName("401 응답 본문에 키 원문이 들어가지 않는다")
    void responseDoesNotEchoKey() throws Exception {
        String expired = keys.issueExpired();

        assertThat(get("/v1/coins", expired).body()).doesNotContain(expired);
    }

    @Test
    @DisplayName("/actuator/health는 키 없이도 200")
    void healthIsPublic() throws Exception {
        assertThat(get("/actuator/health", null).statusCode()).isEqualTo(200);
    }

    private static void assertInvalid(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("API_KEY_INVALID");
        assertThat(response.headers().allValues("X-Request-Id")).hasSize(1);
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
