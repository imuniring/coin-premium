package com.uni.coinpremium.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import eu.rekawek.toxiproxy.Proxy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.jooq.DSLContext;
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
 * MariaDB 장애 시 인증 동작 (Toxiproxy로 주입)
 * - 캐시(단골 수첩)에 있는 키: DB 없이 확인 → 통과
 * - 캐시에 없는 키: 확인할 수 없음 → 401이 아니라 503 AUTH_UNAVAILABLE
 */
@Import({TestcontainersConfig.class, TestApiKeys.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MariaDbOutageTest {

    private static final Duration MAX_RESPONSE = Duration.ofSeconds(3);   // 커넥션 대기 1s + 여유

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
    Proxy mariadbProxy;

    @Autowired
    DSLContext dsl;

    private final HttpClient client = HttpClient.newHttpClient();

    @AfterEach
    void heal() throws Exception {
        mariadbProxy.enable();
        // 커넥션 풀이 다시 붙을 때까지 기다림 (다음 테스트가 키를 발급할 수 있게)
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (true) {
            try {
                dsl.selectOne().fetch();
                return;
            } catch (RuntimeException e) {
                if (System.nanoTime() > deadline) {
                    throw e;
                }
                Thread.sleep(200);
            }
        }
    }

    @Test
    @DisplayName("캐시에 있는 키는 DB가 끊겨도 통과 (200)")
    void cachedKeyPassesWhenDbDown() throws Exception {
        String key = keys.issueActive();
        assertThat(get("/v1/coins", key).statusCode()).isEqualTo(200);   // 이때 DB에서 읽어 캐시에 적힘
        mariadbProxy.disable();

        HttpResponse<String> response = get("/v1/coins", key);

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("캐시에 없는 키는 DB가 끊기면 3초 안에 503 AUTH_UNAVAILABLE (401 아님, WWW-Authenticate 없음)")
    void uncachedKeyIsUnavailableWhenDbDown() throws Exception {
        String key = keys.issueActive();   // 발급만 하고 한 번도 안 씀 → 캐시에 없음
        mariadbProxy.disable();

        long start = System.nanoTime();
        HttpResponse<String> response = get("/v1/coins", key);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(elapsed).isLessThan(MAX_RESPONSE);
        assertThat(response.body()).contains("AUTH_UNAVAILABLE");
        assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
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
