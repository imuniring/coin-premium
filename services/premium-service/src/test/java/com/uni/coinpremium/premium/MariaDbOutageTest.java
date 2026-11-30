package com.uni.coinpremium.premium;

import com.uni.coinpremium.premium.application.port.out.FxRateHistory;
import com.uni.coinpremium.premium.application.port.out.MarketDataRepository;
import com.uni.coinpremium.premium.application.service.PremiumSnapshotService;
import com.uni.coinpremium.premium.domain.FxRate;
import com.uni.coinpremium.premium.domain.PriceQuote;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * MariaDB 장애 시 동작 (Toxiproxy로 장애 주입)
 * - 실시간 조회는 Valkey만 쓰므로 영향 없어야 함
 * - DB를 쓰는 추이 API·스냅샷은 오래 멈추지 않고 빠르게 실패해야 함
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                // ValkeyOutageTest와 똑같이 맞춤 → 컨텍스트·컨테이너 재사용
                "premium.backfill.cron=-",
                "premium.last-known.initial-delay=PT0S",
                "premium.last-known.refresh-interval=PT1S",
                "premium.fx-resync.initial-delay=PT1H"
        }
)
@Import(TestcontainersConfig.class)
class MariaDbOutageTest {

    private static final Duration MAX_RESPONSE = Duration.ofSeconds(2);   // 실시간 조회 (DB 무관)
    private static final Duration MAX_DB_FAILURE = Duration.ofSeconds(5); // DB 장애 시 추이 API (socketTimeout 3초 + 여유)
    private static final Duration MAX_SNAPSHOT = Duration.ofSeconds(10);  // 스냅샷 한 회차 (코인 2개 × 3초 + 여유)

    @LocalServerPort
    int port;

    @Autowired
    Proxy mariadbProxy;

    @Autowired
    MarketDataRepository marketData;

    @Autowired
    PremiumSnapshotService snapshotService;

    @Autowired
    FxRateHistory fxRateHistory;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void ready() {
        // 실시간 조회에 필요한 시세·환율은 Valkey에 신선하게 준비
        Instant now = Instant.now();
        marketData.saveQuote(new PriceQuote("UPBIT", "BTC", new BigDecimal("107000000"), now));
        marketData.saveQuote(new PriceQuote("BINANCE", "BTC", new BigDecimal("79500"), now));
        marketData.saveFxRate(new FxRate(new BigDecimal("1340"), now));
    }

    @AfterEach
    void heal() throws Exception {
        // 다음 테스트에 장애가 남지 않게 원래대로 + 커넥션 풀이 다시 붙을 때까지 대기
        for (var toxic : mariadbProxy.toxics().getAll()) {
            toxic.remove();
        }
        mariadbProxy.enable();
        await().atMost(Duration.ofSeconds(40))
                .ignoreExceptions()
                .until(() -> fxRateHistory.findLatestPublishedUpTo(Instant.now()) != null);
    }

    @Test
    @DisplayName("MariaDB가 죽어도 실시간 김프 조회는 2초 안에 200")
    void realtimeWorksWhenDbDown() throws Exception {
        mariadbProxy.disable();

        long start = System.nanoTime();
        HttpResponse<String> response = get("/v1/coins/BTC/premium");
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isLessThan(MAX_RESPONSE);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"stale\":false");   // DB와 무관하게 Valkey 시세는 신선
    }

    @Test
    @DisplayName("MariaDB가 죽으면 김프 추이 API는 5초 안에 503")   // ← 변경 (2초 → 5초)
    void historyFailsFastWhenDbDown() throws Exception {
        mariadbProxy.disable();

        long start = System.nanoTime();
        HttpResponse<String> response = get("/v1/coins/BTC/premium/history");
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isLessThan(MAX_DB_FAILURE);
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("\"code\":\"HISTORY_UNAVAILABLE\"");
    }

    @Test
    @DisplayName("MariaDB가 죽으면 스냅샷 한 회차가 10초 안에 끝난다 (실패해도 오래 붙잡지 않음)")   // ← 변경 (5초 → 10초)
    void snapshotFailsFastWhenDbDown() throws IOException {
        mariadbProxy.disable();

        long start = System.nanoTime();
        snapshotService.captureAll();   // 코인별 실패는 안에서 잡고 로그만 남김
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isLessThan(MAX_SNAPSHOT);   // ← 변경 (위의 println 삭제)
    }

    @Test
    @DisplayName("MariaDB가 응답하지 않아도 김프 추이 API는 5초 안에 503")
    void historyFailsFastWhenDbHangs() throws Exception {
        // timeout 0 = 연결은 유지하되 응답을 영원히 보내지 않음 (DB 과부하·네트워크 단절과 같은 상황)
        mariadbProxy.toxics().timeout("db-hang", ToxicDirection.DOWNSTREAM, 0);

        long start = System.nanoTime();
        HttpResponse<String> response = get("/v1/coins/BTC/premium/history");
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isLessThan(MAX_DB_FAILURE);
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("\"code\":\"HISTORY_UNAVAILABLE\"");
    }

    @Test
    @DisplayName("MariaDB가 응답하지 않아도 스냅샷 한 회차가 10초 안에 끝난다")   // ← 변경 (5초 → 10초)
    void snapshotFailsFastWhenDbHangs() throws Exception {
        mariadbProxy.toxics().timeout("db-hang", ToxicDirection.DOWNSTREAM, 0);

        long start = System.nanoTime();
        // timeout 설정이 빠지면 무한 대기하므로 별도 스레드로 돌리고 70초까지만 기다림 (테스트가 영원히 안 끝나는 것 방지)
        CompletableFuture<Void> run = CompletableFuture.runAsync(snapshotService::captureAll);
        try {
            run.get(70, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new AssertionError("스냅샷이 70초 안에 끝나지 않음 (DB timeout 설정이 빠졌을 수 있음)", e);
        }
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isLessThan(MAX_SNAPSHOT);   // ← 변경 (위의 println 삭제)
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(60))   // ← 변경 (주석만): 서버가 멈춰도 테스트가 영원히 기다리지 않게
                .GET()
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}