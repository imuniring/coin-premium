package com.uni.coinpremium.premium;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.uni.coinpremium.premium.adapter.out.flag.FlagdBackfillSwitch;
import dev.openfeature.contrib.providers.flagd.Config;
import dev.openfeature.contrib.providers.flagd.FlagdOptions;
import dev.openfeature.contrib.providers.flagd.FlagdProvider;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.NoOpProvider;
import dev.openfeature.sdk.OpenFeatureAPI;
import dev.openfeature.sdk.ProviderState;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.toxiproxy.ToxiproxyContainer;

/**
 * flagd 장애 시 플래그 동작 (IN_PROCESS 방식, ADR 0032)
 * - Spring을 띄우지 않는다: OpenFeatureAPI는 JVM 하나에 하나뿐이라, 기본 provider를 바꾸면
 *   다른 테스트의 Spring 컨텍스트에도 영향을 준다 → 테스트마다 별도 domain을 써서 격리
 * - 앱 → flagd 동기화 연결(8015) 앞에 Toxiproxy를 둬서 끊었다 붙인다 (컨테이너 재시작은 포트가 바뀜)
 * - 플래그 값은 에디터처럼 임시 파일에 쓴 뒤 바꿔치기한다
 *   (내용을 덮어쓰면 flagd가 비워진 순간의 파일을 읽고 이전 값을 유지할 수 있음)
 * - 바꾼 뒤에는 flagd 조회 포트(8013)로 새 값을 답하는지 확인하고 진행한다 (ADR 0032 운영 주의와 같은 절차)
 */
class FlagdOutageTest {

    private static final int PROXY_PORT = 8666;   // Toxiproxy 컨테이너가 미리 열어 두는 포트 중 첫 번째
    private static final Duration RECOVERY = Duration.ofSeconds(30);
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static Network network;
    private static GenericContainer<?> flagd;
    private static ToxiproxyContainer toxiproxy;
    private static Proxy flagdProxy;
    private static Path flagDir;

    private final OpenFeatureAPI api = OpenFeatureAPI.getInstance();
    private String domain;          // 테스트마다 다른 칸: 다른 테스트의 기본 provider와 섞이지 않게
    private Client client;
    private FlagdBackfillSwitch backfillSwitch;

    @BeforeAll
    static void startContainers() throws IOException {
        flagDir = Files.createTempDirectory("flagd-outage");
        writeFlagFile("off");
        makeReadableForContainer(flagDir.resolve("flags.flagd.json"));

        network = Network.newNetwork();
        flagd = new GenericContainer<>("ghcr.io/open-feature/flagd:v0.19.0")   // docker-compose와 같은 버전
                .withNetwork(network)
                .withNetworkAliases("flagd")
                .withExposedPorts(8013)   // 테스트가 flagd에 직접 값을 물어보는 조회 포트
                .withFileSystemBind(flagDir.toString(), "/etc/flagd", BindMode.READ_ONLY)   // 폴더째 마운트 (ADR 0032)
                .withCommand("start", "--uri", "file:/etc/flagd/flags.flagd.json")
                .waitingFor(Wait.forLogMessage(".*Flag IResolver listening.*\\n", 1));
        toxiproxy = new ToxiproxyContainer("ghcr.io/shopify/toxiproxy:2.5.0").withNetwork(network);
        flagd.start();
        toxiproxy.start();

        ToxiproxyClient proxyClient = new ToxiproxyClient(toxiproxy.getHost(), toxiproxy.getControlPort());
        flagdProxy = proxyClient.createProxy("flagd", "0.0.0.0:" + PROXY_PORT, "flagd:8015");   // 동기화 포트
    }

    @AfterAll
    static void stopContainers() {
        toxiproxy.stop();
        flagd.stop();
        network.close();
    }

    @BeforeEach
    void setUp() throws IOException {
        flagdProxy.enable();
        setBackfillFlag("off");   // 앞 테스트가 무엇을 바꿨든 off에서 시작 (flagd 반영까지 확인)
        domain = "flagd-outage-" + UUID.randomUUID();
        client = api.getClient(domain);
        backfillSwitch = new FlagdBackfillSwitch(client);   // 운영 코드의 어댑터를 그대로 사용
    }

    @AfterEach
    void tearDown() throws IOException {
        // 이 칸의 provider만 정리 (api.shutdown()은 다른 테스트의 provider까지 닫음)
        api.setProvider(domain, new NoOpProvider());
        flagdProxy.enable();
    }

    @Test
    @DisplayName("a. flagd에 연결되면 파일의 값(off)으로 평가한다")
    void evaluatesFlagFromFlagd() {
        api.setProviderAndWait(domain, newProvider());

        assertThat(backfillSwitch.isEnabled()).isFalse();
    }

    @Test
    @DisplayName("b. flagd가 끊겨도 마지막 값(off)을 유지한다: 잠깐 끊김(STALE)을 지나 ERROR가 돼도")
    void keepsLastValueWhileFlagdIsDown() throws IOException {
        api.setProviderAndWait(domain, newProvider());
        assertThat(backfillSwitch.isEnabled()).isFalse();

        flagdProxy.disable();   // flagd 장애

        // ERROR가 될 때까지(기본 10초) 매번 확인: 한 번이라도 on(기본값)이 나오면 즉시 실패
        await().atMost(Duration.ofSeconds(20))
                .pollInterval(Duration.ofMillis(500))
                .until(() -> {
                    assertThat(backfillSwitch.isEnabled()).isFalse();
                    return client.getProviderState() == ProviderState.ERROR;
                });
        assertThat(backfillSwitch.isEnabled()).isFalse();   // ERROR 상태에서도 유지
    }

    @Test
    @DisplayName("c. 끊긴 사이 바뀐 값은 flagd가 복구되면 반영된다")
    void appliesChangeAfterFlagdRecovers() throws IOException {
        api.setProviderAndWait(domain, newProvider());
        flagdProxy.disable();
        await().atMost(Duration.ofSeconds(10))
                .until(() -> client.getProviderState() != ProviderState.READY);

        setBackfillFlag("on");   // 끊긴 사이 운영자가 다시 켬 (flagd 자체는 새 값을 알고 있음)
        assertThat(backfillSwitch.isEnabled()).isFalse();   // 앱은 아직 못 받음

        flagdProxy.enable();   // flagd 복구

        await().atMost(RECOVERY).until(backfillSwitch::isEnabled);
        assertThat(client.getProviderState()).isEqualTo(ProviderState.READY);
    }

    @Test
    @DisplayName("d. flagd 없이 시작하면 기본값(on)으로 동작하고, flagd가 뜨면 실제 값(off)을 받는다")
    void startsWithDefaultWithoutFlagd() throws IOException {
        flagdProxy.disable();   // 앱이 뜰 때 flagd에 닿지 않음 (파일은 off)

        api.setProvider(domain, newProvider());   // 운영과 같이 기다리지 않고 등록 (FeatureFlagConfig)

        // 받은 정의가 없으니 기본값 on: 꺼 둔 스위치가 켜지는 알려진 한계 (ADR 0032 트레이드오프)
        assertThat(backfillSwitch.isEnabled()).isTrue();

        // 초기화 대기(deadline × 2 = 4초)가 지나 포기한 뒤에도 기본값 유지
        await().atMost(Duration.ofSeconds(10))
                .until(() -> client.getProviderState() != ProviderState.NOT_READY);
        assertThat(backfillSwitch.isEnabled()).isTrue();

        flagdProxy.enable();   // 뒤늦게 flagd가 뜸

        // 백그라운드 재연결로 실제 값을 받아 옴
        await().atMost(RECOVERY).until(() -> !backfillSwitch.isEnabled());
        assertThat(client.getProviderState()).isEqualTo(ProviderState.READY);
    }

    private static FlagdProvider newProvider() {
        return new FlagdProvider(FlagdOptions.builder()
                .resolverType(Config.Resolver.IN_PROCESS)
                .host(toxiproxy.getHost())
                .port(toxiproxy.getMappedPort(PROXY_PORT))
                .deadline(2000)              // 운영 설정과 같게 (FeatureFlagConfig)
                .retryBackoffMaxMs(1000)     // 테스트 시간 단축: 재연결 대기 최대 5초(기본) → 1초
                .build());
    }

    /** 파일을 바꾸고, flagd가 새 값을 답할 때까지 기다린다 */
    private static void setBackfillFlag(String variant) throws IOException {
        writeFlagFile(variant);
        boolean expected = variant.equals("on");
        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> flagdAnswers() == expected);
    }

    /** 에디터처럼: 임시 파일에 다 쓴 뒤 한 번에 바꿔치기 (반쯤 쓴 파일이나 없는 순간이 생기지 않음) */
    private static void writeFlagFile(String defaultVariant) throws IOException {
        Path target = flagDir.resolve("flags.flagd.json");
        Path temp = Files.createTempFile(flagDir, "flags", ".tmp");
        Files.writeString(temp, """
                {
                  "$schema": "https://flagd.dev/schema/v0/flags.json",
                  "flags": {
                    "backfill-enabled": {
                      "state": "ENABLED",
                      "variants": { "on": true, "off": false },
                      "defaultVariant": "%s"
                    }
                  }
                }
                """.formatted(defaultVariant));
        makeReadableForContainer(temp);
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** flagd 조회 포트(8013)에 직접 묻기: curl로 확인하는 것과 같음 */
    private static boolean flagdAnswers() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://" + flagd.getHost() + ":" + flagd.getMappedPort(8013)
                        + "/flagd.evaluation.v1.Service/ResolveBoolean"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"flagKey\":\"backfill-enabled\",\"context\":{}}"))
                .build();
        String body = HTTP.send(request, HttpResponse.BodyHandlers.ofString()).body();
        return body.replace(" ", "").contains("\"value\":true");
    }

    /** 임시 폴더·파일은 소유자만 읽을 수 있게 만들어짐 → 컨테이너 사용자도 읽을 수 있게 */
    private static void makeReadableForContainer(Path file) throws IOException {
        try {
            Files.setPosixFilePermissions(flagDir, PosixFilePermissions.fromString("rwxr-xr-x"));
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        } catch (UnsupportedOperationException e) {
            // POSIX 권한이 없는 파일 시스템(Windows)에서는 건너뜀
        }
    }
}