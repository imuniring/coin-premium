package com.uni.coinpremium.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
 * premium이 꺼져 있을 때 (아무도 듣지 않는 포트) → 502
 * premium 주소가 다른 설정이 필요해서 GatewayRoutingTest와 클래스를 나눴다.
 */
@Import({TestcontainersConfig.class, TestApiKeys.class})   // gateway가 뜨려면 DB가 필요 + 테스트용 키 발급
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayUpstreamDownTest {

    @DynamicPropertySource
    static void premiumUrl(DynamicPropertyRegistry registry) {
        registry.add("gateway.premium-url", () -> "http://127.0.0.1:" + closedPort());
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

    @Test
    @DisplayName("premium에 연결할 수 없으면 502 UPSTREAM_UNAVAILABLE (요청 ID 포함)")
    void premiumDownIs502() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/coins"))
                        .header("X-API-Key", apiKey)
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(502);
        assertThat(response.body()).contains("UPSTREAM_UNAVAILABLE");
        assertThat(response.headers().allValues("X-Request-Id")).hasSize(1);
    }

    // 빈 포트를 하나 잡았다가 바로 닫음 → 그 포트로 연결하면 거부됨
    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
