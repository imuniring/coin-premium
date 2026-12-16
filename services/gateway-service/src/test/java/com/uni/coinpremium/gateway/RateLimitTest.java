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
 * 요청 수 제한: 한도 3, 창 1분 (테스트 도중 창이 끝나지 않게 길게)
 * 테스트마다 새 키를 발급해서 서로의 숫자가 섞이지 않게 한다
 */
@Import({TestcontainersConfig.class, TestApiKeys.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "gateway.rate-limit.client-limit=3",
        "gateway.rate-limit.window=1m"
})
class RateLimitTest {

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
    @DisplayName("CLIENT 키는 한도 안에서 통과하고, 응답 헤더에 남은 수가 2 → 1 → 0으로 줄어든다")
    void remainingHeaderDecreases() throws Exception {
        String key = keys.issueActive();

        for (int expected = 2; expected >= 0; expected--) {
            HttpResponse<String> response = get("/v1/coins", key);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("X-RateLimit-Limit")).hasValue("3");
            assertThat(response.headers().firstValue("X-RateLimit-Remaining")).hasValue(String.valueOf(expected));
        }
    }

    @Test
    @DisplayName("한도를 넘으면 429 RATE_LIMITED (problem+json, Retry-After, 요청 ID)")
    void rejectsOverLimit() throws Exception {
        String key = keys.issueActive();
        for (int i = 0; i < 3; i++) {
            get("/v1/coins", key);
        }

        HttpResponse<String> response = get("/v1/coins", key);

        assertThat(response.statusCode()).isEqualTo(429);
        assertThat(response.body()).contains("RATE_LIMITED");
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.headers().firstValue("Retry-After")).hasValueSatisfying(
                seconds -> assertThat(Long.parseLong(seconds)).isBetween(1L, 60L));
        assertThat(response.headers().firstValue("X-RateLimit-Remaining")).hasValue("0");
        assertThat(response.headers().allValues("X-Request-Id")).hasSize(1);
    }

    @Test
    @DisplayName("ADMIN 키는 세지 않는다 (한도보다 많이 보내도 200, 남은 수 헤더 없음)")
    void adminIsNotLimited() throws Exception {
        String key = keys.issueAdmin();

        for (int i = 0; i < 5; i++) {
            HttpResponse<String> response = get("/v1/coins", key);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("X-RateLimit-Remaining")).isEmpty();
        }
    }

    @Test
    @DisplayName("403으로 막힌 요청은 세지 않는다 (CLIENT로 /admin 5번 뒤에도 /v1 남은 수는 2)")
    void forbiddenRequestsAreNotCounted() throws Exception {
        String key = keys.issueActive();
        for (int i = 0; i < 5; i++) {
            assertThat(get("/admin/api-keys", key).statusCode()).isEqualTo(403);
        }

        HttpResponse<String> response = get("/v1/coins", key);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("X-RateLimit-Remaining")).hasValue("2");
    }

    @Test
    @DisplayName("키 없이 들어오는 /actuator/health 는 세지 않는다")
    void healthIsNotLimited() throws Exception {
        HttpResponse<String> response = get("/actuator/health", null);

        assertThat(response.headers().firstValue("X-RateLimit-Remaining")).isEmpty();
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
