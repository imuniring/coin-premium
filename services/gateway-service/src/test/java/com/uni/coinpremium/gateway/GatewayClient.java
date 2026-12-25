package com.uni.coinpremium.gateway;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.core.env.Environment;

/**
 * 테스트용 gateway 호출 도우미: 바깥 클라이언트처럼 실제 HTTP로 부른다
 * 랜덤 포트는 서버가 뜬 뒤에야 정해지므로, 만들 때가 아니라 요청할 때마다 읽는다
 */
@TestComponent
public class GatewayClient {

    private final Environment environment;
    private final HttpClient client = HttpClient.newHttpClient();

    public GatewayClient(Environment environment) {
        this.environment = environment;
    }

    /** apiKey가 null이면 X-API-Key 헤더 없이 보낸다 */
    public HttpResponse<String> get(String path, String apiKey) throws IOException, InterruptedException {
        return send(request(path, apiKey));
    }

    /** 헤더나 본문을 더 붙여야 할 때: request(...)로 시작해 덧붙인 뒤 send(...) */
    public HttpRequest.Builder request(String path, String apiKey) {
        String port = environment.getRequiredProperty("local.server.port");   // @LocalServerPort와 같은 값
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (apiKey != null) {
            request.header("X-API-Key", apiKey);
        }
        return request;
    }

    public HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
