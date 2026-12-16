package com.uni.coinpremium.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Valkey 장애 시 gateway 동작 (Toxiproxy로 주입): 요청 수 제한만 건너뛰고 요청은 통과 (ADR 0037 fail-open)
 */
@Import({TestcontainersConfig.class, TestApiKeys.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ValkeyOutageTest {

    private static final Duration MAX_RESPONSE = Duration.ofSeconds(2);   // Valkey 대기 한도 500ms(연결은 1s) + 여유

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

    @Autowired
    Proxy valkeyProxy;

    private final HttpClient client = HttpClient.newHttpClient();

    @AfterEach
    void heal() throws IOException {
        // 다음 테스트에 장애가 남지 않게 원래대로
        for (var toxic : valkeyProxy.toxics().getAll()) {
            toxic.remove();
        }
        valkeyProxy.enable();
    }

    @Test
    @DisplayName("Valkey가 끊기면 세지 않고 통과: 2초 안에 200, X-RateLimit 헤더 없음")
    void passesWhenValkeyDown() throws Exception {
        String key = keys.issueActive();
        valkeyProxy.disable();

        long start = System.nanoTime();
        HttpResponse<String> response = get("/v1/coins", key);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(elapsed).isLessThan(MAX_RESPONSE);
        assertThat(response.headers().firstValue("X-RateLimit-Remaining")).isEmpty();
    }

    @Test
    @DisplayName("Valkey가 3초씩 늦으면 기다리지 않고 통과: 2초 안에 200 (대기 한도 500ms)")
    void passesWhenValkeySlow() throws Exception {
        String key = keys.issueActive();
        valkeyProxy.toxics().latency("slow", ToxicDirection.DOWNSTREAM, 3_000);

        long start = System.nanoTime();
        HttpResponse<String> response = get("/v1/coins", key);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(elapsed).isLessThan(MAX_RESPONSE);
    }

    @Test
    @DisplayName("Valkey가 끊겨도 /actuator/health는 UP (요청을 통과시키므로 gateway는 정상)")
    void healthStaysUpWhenValkeyDown() throws Exception {
        valkeyProxy.disable();

        HttpResponse<String> response = get("/actuator/health", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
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
