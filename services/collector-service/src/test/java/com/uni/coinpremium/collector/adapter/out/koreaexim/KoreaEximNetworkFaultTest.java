package com.uni.coinpremium.collector.adapter.out.koreaexim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.uni.coinpremium.collector.application.port.out.ExchangeRateFetchException;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import eu.rekawek.toxiproxy.model.Toxic;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.Testcontainers;
import org.testcontainers.toxiproxy.ToxiproxyContainer;

/**
 * 환율 API 네트워크 장애 주입 테스트
 * - KoreaEximResilienceTest는 HTTP 응답 코드 장애, 이 테스트는 응답 코드조차 못 받는 장애를 검증
 * - 경로: KoreaEximClient → Toxiproxy(컨테이너) → 가짜 수출입은행 서버(내 PC)
 */
@SpringBootTest(
        classes = KoreaEximNetworkFaultTest.TestConfig.class,
        properties = {
                "exchange.koreaexim.request-timeout=1s",   // 응답 지연 시나리오를 빠르게
                "exchange.koreaexim.connect-timeout=1s",
                "resilience4j.retry.instances.koreaexim.wait-duration=10ms",
                "resilience4j.circuitbreaker.instances.koreaexim.wait-duration-in-open-state=1s"   // 회복 시나리오를 빠르게
        }
)
class KoreaEximNetworkFaultTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 25);
    private static final String SUCCESS_BODY = """
            [{"result":1,"cur_unit":"USD","deal_bas_r":"1,330.8"}]""";
    private static final int PROXY_PORT = 8666;   // Toxiproxy 컨테이너가 미리 열어 두는 첫 번째 포트

    // 순서 중요: 서버 시작 → 호스트 포트 노출 → Toxiproxy 시작 (컨테이너가 뜬 뒤에 노출하면 연결 안 됨)
    private static final HttpServer server = startServer();
    private static final ToxiproxyContainer toxiproxy = startToxiproxy();
    private static final Proxy proxy = createProxy();

    /** 앱 전체가 아니라 테스트할 빈만 띄움 (WebSocket·스케줄러는 제외) */
    @Configuration
    @EnableAutoConfiguration
    @EnableConfigurationProperties(KoreaEximProperties.class)
    @Import({KoreaEximClient.class, KoreaEximResilienceLogger.class})
    static class TestConfig {
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        // 클라이언트가 가짜 서버가 아니라 Toxiproxy 주소로 요청하게
        registry.add("exchange.koreaexim.url",
                () -> "http://" + toxiproxy.getHost() + ":" + toxiproxy.getMappedPort(PROXY_PORT) + "/");
        registry.add("exchange.koreaexim.api-key", () -> "test-key");
    }

    @Autowired
    KoreaEximClient client;

    @Autowired
    CircuitBreakerRegistry circuitBreakerRegistry;

    @BeforeEach
    void reset() throws IOException {
        // 이전 테스트의 장애 주입을 걷어내고 서킷도 초기화 (컨텍스트·컨테이너를 테스트끼리 공유)
        for (Toxic toxic : proxy.toxics().getAll()) {
            toxic.remove();
        }
        proxy.enable();
        circuitBreaker().reset();
    }

    @Test
    @DisplayName("응답이 timeout보다 늦으면 재시도 대상으로 분류되고, 3번 실패하면 서킷이 열린다")
    void slowResponseOpensCircuit() throws IOException {
        proxy.toxics().latency("slow", ToxicDirection.DOWNSTREAM, 2_000);   // 응답 2초 지연 > timeout 1초

        assertRetryableFailure();
        assertThat(circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    @DisplayName("서버에 연결할 수 없으면 재시도 대상으로 분류되고, 3번 실패하면 서킷이 열린다")
    void connectionFailureOpensCircuit() throws IOException {
        proxy.disable();   // 서버 다운처럼 연결 자체를 받지 않음

        assertRetryableFailure();
        assertThat(circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    @DisplayName("응답 도중 연결이 끊기면 재시도 대상으로 분류되고, 3번 실패하면 서킷이 열린다")
    void cutResponseOpensCircuit() throws IOException {
        proxy.toxics().limitData("cut", ToxicDirection.DOWNSTREAM, 10);   // 10바이트만 보내고 끊음

        assertRetryableFailure();
        assertThat(circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    @DisplayName("장애가 끝나면 OPEN 대기 후 한 번 성공으로 서킷이 닫힌다")
    void circuitRecoversAfterOutage() throws Exception {
        proxy.disable();
        assertRetryableFailure();
        assertThat(circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

        proxy.enable();               // 장애 종료
        Thread.sleep(1_200);          // OPEN 대기(테스트 1초)가 지나야 HALF_OPEN 시험 호출 허용

        assertThat(client.fetchUsdKrw(DATE)).isPresent();   // HALF_OPEN 시험 호출 1번 성공
        assertThat(circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    /** 장애 원인과 관계없이 '재시도할 만한 실패'로 분류됐는지 확인 */
    private void assertRetryableFailure() {
        assertThatThrownBy(() -> client.fetchUsdKrw(DATE))
                .isInstanceOfSatisfying(ExchangeRateFetchException.class,
                        e -> assertThat(e.isRetryable()).isTrue());
    }

    private CircuitBreaker circuitBreaker() {
        return circuitBreakerRegistry.circuitBreaker("koreaexim");
    }

    private static HttpServer startServer() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);   // 0 = 빈 포트 자동 선택
            s.createContext("/", exchange -> {
                byte[] body = SUCCESS_BODY.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException("가짜 서버 시작 실패", e);
        }
    }

    private static ToxiproxyContainer startToxiproxy() {
        Testcontainers.exposeHostPorts(server.getAddress().getPort());   // 컨테이너에서 내 PC 포트로 터널
        ToxiproxyContainer container = new ToxiproxyContainer("ghcr.io/shopify/toxiproxy:2.5.0");
        container.start();
        return container;
    }

    private static Proxy createProxy() {
        try {
            ToxiproxyClient client = new ToxiproxyClient(toxiproxy.getHost(), toxiproxy.getControlPort());
            return client.createProxy("koreaexim", "0.0.0.0:" + PROXY_PORT,
                    "host.testcontainers.internal:" + server.getAddress().getPort());
        } catch (IOException e) {
            throw new IllegalStateException("Toxiproxy 프록시 생성 실패", e);
        }
    }
}