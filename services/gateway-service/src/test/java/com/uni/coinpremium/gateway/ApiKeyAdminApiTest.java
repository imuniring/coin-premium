package com.uni.coinpremium.gateway;

import static com.uni.coinpremium.gateway.jooq.Tables.API_KEY;
import static org.assertj.core.api.Assertions.assertThat;

import com.uni.coinpremium.gateway.apikey.ApiKeys;
import com.uni.coinpremium.gateway.jooq.tables.records.ApiKeyRecord;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 키 관리 API: 발급·목록·폐기·교체 (실제 gateway + MariaDB + 가짜 premium)
 */
@Import({TestcontainersConfig.class, TestApiKeys.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiKeyAdminApiTest {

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
    DSLContext dsl;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    @DisplayName("발급: 201, 원문은 응답에 한 번, no-store, 받은 키로 바로 /v1 통과")
    void issueReturnsRawKeyOnce() throws Exception {
        HttpResponse<String> response = post(keys.issueAdmin(), """
                {"name": "모바일 앱", "role": "CLIENT"}
                """);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(
                value -> assertThat(value).contains("no-store"));

        JsonNode body = json.readTree(response.body());
        String raw = body.get("key").asText();
        assertThat(ApiKeys.isWellFormed(raw)).isTrue();
        assertThat(body.get("prefix").asText()).isEqualTo(ApiKeys.prefix(raw));
        assertThat(body.get("name").asText()).isEqualTo("모바일 앱");
        assertThat(body.get("role").asText()).isEqualTo("CLIENT");
        assertThat(body.get("expiresAt").isNull()).isTrue();   // 생략하면 무기한

        assertThat(get("/v1/coins", raw).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("발급: DB에는 원문이 아니라 지문만 저장된다")
    void issueStoresOnlyHash() throws Exception {
        JsonNode body = json.readTree(post(keys.issueAdmin(), """
                {"name": "내부 배치", "role": "CLIENT"}
                """).body());
        String raw = body.get("key").asText();

        ApiKeyRecord row = dsl.fetchOne(API_KEY, API_KEY.ID.eq(body.get("id").asLong()));

        assertThat(row.getKeyHash()).isEqualTo(ApiKeys.hash(raw));
        assertThat(row.getKeyHash()).isNotEqualTo(raw);
    }

    @Test
    @DisplayName("목록: prefix·name·상태만 있고 원문·지문은 없다, 폐기된 키는 REVOKED")
    void listShowsStatusWithoutSecrets() throws Exception {
        String admin = keys.issueAdmin();
        String raw = json.readTree(post(admin, """
                {"name": "목록 확인용", "role": "CLIENT"}
                """).body()).get("key").asText();
        String revoked = keys.issueRevoked();

        HttpResponse<String> response = get("/admin/api-keys", admin);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .doesNotContain(raw)
                .doesNotContain(ApiKeys.hash(raw))
                .doesNotContain("hash");
        JsonNode list = json.readTree(response.body());
        assertThat(findByPrefix(list, ApiKeys.prefix(raw)).get("status").asText()).isEqualTo("ACTIVE");
        assertThat(findByPrefix(list, ApiKeys.prefix(revoked)).get("status").asText()).isEqualTo("REVOKED");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "{\"name\": \"  \", \"role\": \"CLIENT\"}",                                   // 이름 비어 있음
            "{\"name\": \"과거 만료\", \"role\": \"CLIENT\", \"expiresAt\": \"2020-01-01T00:00:00Z\"}",
            "{\"name\": \"역할 없음\"}",
            "{\"name\": \"없는 역할\", \"role\": \"SUPER\"}",
            "이건 JSON이 아님"
    })
    @DisplayName("발급: 잘못된 요청은 400 INVALID_REQUEST")
    void invalidIssueRequestIs400(String requestBody) throws Exception {
        HttpResponse<String> response = post(keys.issueAdmin(), requestBody);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("INVALID_REQUEST");
        assertThat(response.body()).doesNotContain("SUPER");   // 입력값을 응답에 되돌려 주지 않음
    }

    @Test
    @DisplayName("발급: CLIENT 키로는 403")
    void clientCannotIssue() throws Exception {
        HttpResponse<String> response = post(keys.issueActive(), """
                {"name": "몰래 발급", "role": "ADMIN"}
                """);

        assertThat(response.statusCode()).isEqualTo(403);
    }

    @Test
    @DisplayName("폐기: 200 REVOKED, 캐시에 있던 키도 이 gateway에서는 바로 401")
    void revokeTakesEffectImmediately() throws Exception {
        String admin = keys.issueAdmin();
        JsonNode issued = issueViaApi(admin, "폐기 대상", "CLIENT");
        String raw = issued.get("key").asText();
        assertThat(get("/v1/coins", raw).statusCode()).isEqualTo(200);   // 한 번 써서 캐시(수첩)에 올려 둠

        HttpResponse<String> response = postTo(revokePath(issued), admin, null);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        assertThat(body.get("status").asText()).isEqualTo("REVOKED");
        assertThat(body.get("revokedAt").isNull()).isFalse();
        assertThat(get("/v1/coins", raw).statusCode()).isEqualTo(401);   // TTL(30s)을 기다리지 않음
    }

    @Test
    @DisplayName("폐기: 두 번 보내도 200, 폐기 시각은 처음 그대로")
    void revokeTwiceKeepsFirstTime() throws Exception {
        String admin = keys.issueAdmin();
        JsonNode issued = issueViaApi(admin, "두 번 폐기", "CLIENT");

        String first = json.readTree(postTo(revokePath(issued), admin, null).body()).get("revokedAt").asText();
        HttpResponse<String> second = postTo(revokePath(issued), admin, null);

        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(json.readTree(second.body()).get("revokedAt").asText()).isEqualTo(first);
    }

    @Test
    @DisplayName("폐기: 없는 id는 404 API_KEY_NOT_FOUND, 숫자가 아닌 id는 400 INVALID_REQUEST")
    void revokeUnknownOrMalformedId() throws Exception {
        String admin = keys.issueAdmin();

        HttpResponse<String> unknown = postTo("/admin/api-keys/999999999/revoke", admin, null);
        HttpResponse<String> malformed = postTo("/admin/api-keys/abc/revoke", admin, null);

        assertThat(unknown.statusCode()).isEqualTo(404);
        assertThat(unknown.body()).contains("API_KEY_NOT_FOUND");
        assertThat(malformed.statusCode()).isEqualTo(400);
        assertThat(malformed.body()).contains("INVALID_REQUEST");
    }

    @Test
    @DisplayName("폐기: 지금 요청에 쓰는 ADMIN 키로 자기 자신은 폐기할 수 없다 (400)")
    void cannotRevokeOwnKey() throws Exception {
        JsonNode otherAdmin = issueViaApi(keys.issueAdmin(), "두 번째 관리자", "ADMIN");

        HttpResponse<String> response = postTo(revokePath(otherAdmin), otherAdmin.get("key").asText(), null);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("INVALID_REQUEST");
    }

    @Test
    @DisplayName("교체: 201, 새 키 발급 + 옛 키는 기본 24시간 동안 함께 통과")
    void rotateKeepsOldKeyDuringGrace() throws Exception {
        String admin = keys.issueAdmin();
        JsonNode issued = issueViaApi(admin, "교체 대상", "CLIENT");
        String oldRaw = issued.get("key").asText();
        Instant before = Instant.now();

        HttpResponse<String> response = postTo(rotatePath(issued), admin, null);   // 본문 없음 → 기본 유예

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(
                value -> assertThat(value).contains("no-store"));
        JsonNode body = json.readTree(response.body());
        String newRaw = body.get("newKey").get("key").asText();
        assertThat(newRaw).isNotEqualTo(oldRaw);
        assertThat(body.get("newKey").get("name").asText()).isEqualTo("교체 대상");
        assertThat(body.get("newKey").get("role").asText()).isEqualTo("CLIENT");

        Instant oldExpiresAt = Instant.parse(body.get("oldKey").get("expiresAt").asText());
        assertThat(oldExpiresAt).isBetween(before.plus(Duration.ofHours(24)).minusSeconds(60),
                Instant.now().plus(Duration.ofHours(24)).plusSeconds(60));
        assertThat(body.get("oldKey").get("status").asText()).isEqualTo("ACTIVE");

        assertThat(get("/v1/coins", oldRaw).statusCode()).isEqualTo(200);
        assertThat(get("/v1/coins", newRaw).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("교체: graceSeconds 0이면 옛 키는 바로 401, 새 키는 200")
    void rotateWithZeroGrace() throws Exception {
        String admin = keys.issueAdmin();
        JsonNode issued = issueViaApi(admin, "즉시 교체", "CLIENT");
        String oldRaw = issued.get("key").asText();
        assertThat(get("/v1/coins", oldRaw).statusCode()).isEqualTo(200);   // 캐시에 올려 둠

        JsonNode body = json.readTree(postTo(rotatePath(issued), admin, """
                {"graceSeconds": 0}
                """).body());

        assertThat(get("/v1/coins", oldRaw).statusCode()).isEqualTo(401);
        assertThat(get("/v1/coins", body.get("newKey").get("key").asText()).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("교체: 유예가 최대(7일)를 넘거나, 폐기된 키를 교체하면 400")
    void rotateRejectsBadRequests() throws Exception {
        String admin = keys.issueAdmin();
        JsonNode active = issueViaApi(admin, "유예 초과", "CLIENT");
        JsonNode revoked = issueViaApi(admin, "폐기 후 교체", "CLIENT");
        postTo(revokePath(revoked), admin, null);

        HttpResponse<String> tooLong = postTo(rotatePath(active), admin, """
                {"graceSeconds": 691200}
                """);
        HttpResponse<String> notActive = postTo(rotatePath(revoked), admin, null);

        assertThat(tooLong.statusCode()).isEqualTo(400);
        assertThat(notActive.statusCode()).isEqualTo(400);
        assertThat(notActive.body()).contains("REVOKED");
    }

    private JsonNode issueViaApi(String admin, String name, String role) throws Exception {
        return json.readTree(post(admin, "{\"name\": \"" + name + "\", \"role\": \"" + role + "\"}").body());
    }

    private static String revokePath(JsonNode key) {
        return "/admin/api-keys/" + key.get("id").asLong() + "/revoke";
    }

    private static String rotatePath(JsonNode key) {
        return "/admin/api-keys/" + key.get("id").asLong() + "/rotate";
    }

    private static JsonNode findByPrefix(JsonNode list, String prefix) {
        for (JsonNode item : list) {
            if (prefix.equals(item.get("prefix").asText())) {
                return item;
            }
        }
        throw new AssertionError("목록에 없음: " + prefix);
    }

    private HttpResponse<String> post(String apiKey, String body) throws Exception {
        return postTo("/admin/api-keys", apiKey, body);
    }

    /** body가 null이면 본문 없이 보낸다 */
    private HttpResponse<String> postTo(String path, String apiKey, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).header("X-API-Key", apiKey);
        if (body == null) {
            request.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String apiKey) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri(path)).header("X-API-Key", apiKey).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static FakePremium startPremium() {
        try {
            return new FakePremium();
        } catch (IOException e) {
            throw new IllegalStateException("가짜 premium 기동 실패", e);
        }
    }
}
