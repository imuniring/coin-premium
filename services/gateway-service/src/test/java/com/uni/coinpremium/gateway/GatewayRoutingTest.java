package com.uni.coinpremium.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * gateway를 실제로 띄우고 가짜 premium 앞에서 동작을 확인한다.
 * 응답 대기 한도는 테스트 시간을 줄이려고 0.5초로 낮춘다 (가짜 premium의 느린 응답은 1.5초).
 */
@Import({TestcontainersConfig.class, TestApiKeys.class})   // gateway가 뜨려면 DB가 필요 + 테스트용 키 발급
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.http.clients.read-timeout=500ms")
class GatewayRoutingTest {

    // 스프링이 뜨기 전에 주소가 정해져 있어야 하므로 static으로 먼저 띄운다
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
    TestApiKeys testApiKeys;

    private String apiKey;   // 유효한 CLIENT 키 원문 (인증은 ApiKeyAuthenticationTest에서 따로 확인)

    @BeforeEach
    void issueKey() {
        apiKey = testApiKeys.issueActive();
    }

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("/v1/** 요청을 premium으로 보내고 응답을 그대로 돌려준다")
    void routesToPremium() throws Exception {
        HttpResponse<String> response = get("/v1/coins", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"coins\":[]}");
    }

    @Test
    @DisplayName("gateway가 만든 요청 ID를 premium에 넘기고, 응답 헤더에는 한 번만 붙인다")
    void forwardsGeneratedRequestIdOnce() throws Exception {
        HttpResponse<String> response = get("/v1/coins", null);

        // premium도 같은 헤더를 돌려주지만 RemoveResponseHeader로 지워져 하나만 남아야 함
        assertThat(response.headers().allValues("X-Request-Id")).hasSize(1);
        assertThat(premium.lastRequestId())
                .isNotBlank()
                .isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
    }

    @Test
    @DisplayName("클라이언트가 보낸 유효한 요청 ID는 그대로 premium까지 이어진다")
    void keepsClientRequestId() throws Exception {
        HttpResponse<String> response = get("/v1/coins", "my-test-1");

        assertThat(premium.lastRequestId()).isEqualTo("my-test-1");
        assertThat(response.headers().allValues("X-Request-Id")).containsExactly("my-test-1");
    }

    @Test
    @DisplayName("premium이 직접 만든 에러(503)는 바꾸지 않고 그대로 전달한다")
    void passesThroughPremiumError() throws Exception {
        HttpResponse<String> response = get("/v1/unavailable", null);

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("MARKET_DATA_UNAVAILABLE");
    }

    @Test
    @DisplayName("premium 응답이 대기 한도를 넘으면 504 UPSTREAM_TIMEOUT")
    void slowPremiumIs504() throws Exception {
        HttpResponse<String> response = get("/v1/slow", null);

        assertThat(response.statusCode()).isEqualTo(504);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.body()).contains("UPSTREAM_TIMEOUT");
        assertThat(response.headers().allValues("X-Request-Id")).hasSize(1);   // 에러 응답에도 요청 ID
    }

    @Test
    @DisplayName("/v1로 시작하지 않는 경로는 premium으로 보내지 않고 gateway가 404")
    void unknownPathIs404() throws Exception {
        HttpResponse<String> response = get("/v2/coins", null);

        assertThat(response.statusCode()).isEqualTo(404);
    }

    private HttpResponse<String> get(String path, String requestId) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("X-API-Key", apiKey);
        if (requestId != null) {
            request.header("X-Request-Id", requestId);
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
