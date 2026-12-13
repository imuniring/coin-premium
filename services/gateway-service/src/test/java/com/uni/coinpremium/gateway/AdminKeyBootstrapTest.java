package com.uni.coinpremium.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.uni.coinpremium.gateway.apikey.AdminKeyBootstrap;
import com.uni.coinpremium.gateway.apikey.ApiKeys;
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
 * 첫 ADMIN 키: 기동 시 환경변수(여기서는 테스트 속성)의 원문을 등록
 * 이 클래스는 속성이 달라 자기만의 Spring 컨텍스트·MariaDB 컨테이너로 뜬다 → 처음엔 ADMIN이 없는 빈 DB
 */
@Import(TestcontainersConfig.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminKeyBootstrapTest {

    private static final String BOOTSTRAP_KEY = ApiKeys.generate().raw();
    private static final FakePremium premium = startPremium();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("gateway.premium-url", premium::url);
        registry.add("gateway.api-key.bootstrap.admin-key", () -> BOOTSTRAP_KEY);
    }

    @AfterAll
    static void stopPremium() {
        premium.stop();
    }

    @LocalServerPort
    int port;

    @Autowired
    AdminKeyBootstrap bootstrap;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("기동 시 등록된 키로 키 관리 API를 쓸 수 있다")
    void bootstrapKeyIsAdmin() throws Exception {
        assertThat(get("/admin/api-keys", BOOTSTRAP_KEY).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("같은 키로 다시 실행하면 건너뛴다 (재시작해도 중복 등록 없음)")
    void sameKeyIsSkipped() {
        assertThat(bootstrap.bootstrap(BOOTSTRAP_KEY)).isFalse();
    }

    @Test
    @DisplayName("유효한 ADMIN이 이미 있으면 다른 키도 등록하지 않는다")
    void anotherKeyIsSkippedWhenAdminExists() throws Exception {
        String another = ApiKeys.generate().raw();

        assertThat(bootstrap.bootstrap(another)).isFalse();
        assertThat(get("/admin/api-keys", another).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("형식이 틀리면 기동을 멈추는 예외, 메시지에 값은 없다")
    void malformedKeyFails() {
        assertThatThrownBy(() -> bootstrap.bootstrap("my-secret-admin"))
                .isInstanceOf(IllegalStateException.class)
                .message().doesNotContain("my-secret-admin");
    }

    private HttpResponse<String> get(String path, String apiKey) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("X-API-Key", apiKey)
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static FakePremium startPremium() {
        try {
            return new FakePremium();
        } catch (IOException e) {
            throw new IllegalStateException("가짜 premium 기동 실패", e);
        }
    }
}
