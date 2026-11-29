package com.uni.coinpremium.premium;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.uni.coinpremium.contract.ExchangeRateEvent;
import com.uni.coinpremium.contract.FiatCurrency;
import com.uni.coinpremium.contract.RateSource;
import com.uni.coinpremium.contract.Topics;
import com.uni.coinpremium.premium.application.exception.MarketDataUnavailableException;
import com.uni.coinpremium.premium.application.port.out.FxRateHistory;
import com.uni.coinpremium.premium.application.port.out.MarketDataRepository;
import com.uni.coinpremium.premium.application.service.FxRateResyncService;
import com.uni.coinpremium.premium.domain.FxRate;
import com.uni.coinpremium.premium.domain.PriceQuote;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Valkey 장애 시 김프 조회 API 동작 (Toxiproxy로 장애 주입)
 * 2단계 완료 기준: 장애에도 조회 API가 빠르게, 정상 형식으로 응답
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "premium.backfill.cron=-",                  // 공백 보정 스케줄러 끄기
                "premium.last-known.initial-delay=PT0S",    // 기억 갱신은 바로 시작
                "premium.last-known.refresh-interval=PT1S", // 테스트에선 1초마다
                "premium.fx-resync.initial-delay=PT1H"   // 이 클래스에선 스케줄러를 끄고 직접 호출 (#97 재시도 테스트와 섞이지 않게)
        }
)
@Import(TestcontainersConfig.class)
class ValkeyOutageTest {

    private static final Duration MAX_RESPONSE = Duration.ofSeconds(2);   // 장애 중에도 이 안에 응답해야 함

    @LocalServerPort
    int port;

    @Autowired
    Proxy valkeyProxy;

    @Autowired
    MarketDataRepository marketData;

    @Autowired
    KafkaTemplate<String, String> kafka;   // Boot 기본 프로듀서 (String 직렬화)

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    FxRateHistory fxRateHistory;

    @Autowired
    StringRedisTemplate redis;   // Valkey 데이터 유실 재현용

    @Autowired
    FxRateResyncService fxRateResync;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void ready() throws Exception {
        // 신선한 시세·환율만 넣고 API는 부르지 않는다
        // → 기억은 갱신 스케줄러(1초 주기)가 채워야 함 (다중 인스턴스에서 API 호출이 없는 인스턴스와 같은 상황)
        Instant now = Instant.now();
        marketData.saveQuote(new PriceQuote("UPBIT", "BTC", new BigDecimal("107000000"), now));
        marketData.saveQuote(new PriceQuote("BINANCE", "BTC", new BigDecimal("79500"), now));
        marketData.saveFxRate(new FxRate(new BigDecimal("1340"), now));
        Thread.sleep(1500);   // 갱신 주기(1초)보다 조금 길게
    }

    @AfterEach
    void heal() throws Exception {
        // 다음 테스트에 장애가 남지 않게 원래대로
        for (var toxic : valkeyProxy.toxics().getAll()) {
            toxic.remove();
        }
        valkeyProxy.enable();
        awaitValkeyRecovered();
    }

    @Test
    @DisplayName("Valkey가 응답하지 않아도 2초 안에 응답한다")
    void valkeyHangs() throws Exception {
        // timeout 0 = 연결은 유지하되 응답을 영원히 보내지 않음 (docker pause와 같은 상황)
        valkeyProxy.toxics().timeout("valkey-hang", ToxicDirection.DOWNSTREAM, 0);

        long start = System.nanoTime();
        HttpResponse<String> response = getPremium();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isLessThan(MAX_RESPONSE);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"stale\":true");
    }

    @Test
    @DisplayName("Valkey 연결이 끊겨도 마지막 값으로 200 + stale을 응답한다")
    void valkeyDown() throws Exception {
        valkeyProxy.disable();   // 연결 차단 (docker stop과 같은 상황)

        HttpResponse<String> response = getPremium();

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"stale\":true");
    }

    @Test
    @DisplayName("기억해 둔 값도 없으면 503 MARKET_DATA_UNAVAILABLE (ProblemDetail)")
    void noLastKnownValue() throws Exception {
        valkeyProxy.disable();

        HttpResponse<String> response = get("/v1/coins/ETH/premium");   // 한 번도 조회한 적 없는 코인

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("\"code\":\"MARKET_DATA_UNAVAILABLE\"");
    }

    @Test
    @DisplayName("Valkey 장애 중 받은 환율 이벤트는 유실되지 않고 복구 후 반영된다")
    void fxRateEventSurvivesOutage() throws Exception {
        valkeyProxy.disable();

        // ready()의 1340보다 나중에 고시된 새 환율
        Instant publishedAt = nowMillis();
        ExchangeRateEvent event = ExchangeRateEvent.of(FiatCurrency.USD, FiatCurrency.KRW,
                new BigDecimal("1390"), RateSource.KOREAEXIM, publishedAt, publishedAt);
        kafka.send(Topics.EXCHANGE_RATE, jsonMapper.writeValueAsString(event)).get();

        // 장애 중: 리스너가 재시도하는 동안에도 DB 이력은 먼저 저장돼 있어야 함
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(fxRateHistory.findLatestPublishedUpTo(publishedAt))
                        .hasValueSatisfying(r -> assertThat(r.rate()).isEqualByComparingTo("1390")));

        // 재시도가 여러 번 일어나도록 장애를 유지 (0s → 1s → 3s → 7s, 약 4번 시도)
        Thread.sleep(8_000);

        valkeyProxy.enable();

        // 복구 후: 재시도 성공 → Valkey에 새 환율 반영
        // (재연결 + 다음 재시도 차례까지 기다림, 백오프 최대 30초 고려)
        await().atMost(Duration.ofSeconds(40))
                .ignoreException(MarketDataUnavailableException.class)
                .untilAsserted(() -> assertThat(marketData.findFxRate())
                        .hasValueSatisfying(r -> assertThat(r.rate()).isEqualByComparingTo("1390")));
    }

    @Test
    @DisplayName("Valkey 환율이 사라지면 DB 이력에서 복구한다")
    void fxRateRestoredWhenMissing() {
        fxRateHistory.save(new FxRate(new BigDecimal("1400"), nowMillis()), "test-resync-missing");
        redis.delete("fx:USD-KRW");   // 볼륨 삭제처럼 Valkey에서 환율 키가 사라진 상황 (키 이름은 ValkeyMarketDataRepository와 동일)

        fxRateResync.resync();

        assertThat(marketData.findFxRate())
                .hasValueSatisfying(r -> assertThat(r.rate()).isEqualByComparingTo("1400"));
    }

    @Test
    @DisplayName("Valkey 환율이 DB 이력보다 오래되면 최신으로 바꾼다")
    void fxRateRefreshedWhenStale() {
        // ready()에서 Valkey에 넣은 1340보다 나중에 고시된 환율이 DB에만 있는 상황
        fxRateHistory.save(new FxRate(new BigDecimal("1410"), nowMillis()), "test-resync-stale");

        fxRateResync.resync();

        assertThat(marketData.findFxRate())
                .hasValueSatisfying(r -> assertThat(r.rate()).isEqualByComparingTo("1410"));
    }

    /** Valkey는 밀리초까지만 저장하므로 DB(마이크로초)와 비교가 어긋나지 않게 맞춘다 */
    private static Instant nowMillis() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    private HttpResponse<String> getPremium() throws Exception {
        return get("/v1/coins/BTC/premium");
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** Toxiproxy를 되돌려도 Valkey 클라이언트의 재연결은 잠깐 걸리므로, 실제로 명령이 통할 때까지 기다린다 */
    private void awaitValkeyRecovered() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (true) {
            try {
                marketData.findFxRate();   // 가벼운 읽기 한 번
                return;                    // 통하면 회복 완료
            } catch (MarketDataUnavailableException e) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("Valkey가 10초 안에 회복되지 않음", e);
                }
                Thread.sleep(100);
            }
        }
    }
}