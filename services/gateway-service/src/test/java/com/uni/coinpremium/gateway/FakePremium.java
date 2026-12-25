package com.uni.coinpremium.gateway;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 테스트용 가짜 premium (JDK 내장 HTTP 서버, 의존성 추가 없음)
 * - /v1/coins       : 200, 받은 X-Request-Id를 기억하고 응답 헤더에도 넣어 돌려줌 (진짜 premium과 같은 동작)
 *                     받은 X-API-Key도 기억 (gateway가 지웠는지 확인용)
 * - /v1/unavailable : 503 problem+json (premium이 만든 에러를 gateway가 그대로 전달하는지 확인용)
 * - /v1/slow        : 정해진 시간 뒤에 200 (gateway 응답 대기 초과 확인용)
 */
class FakePremium {

    static final Duration SLOW_DELAY = Duration.ofMillis(1500);

    private final HttpServer server;
    private final AtomicReference<String> lastRequestId = new AtomicReference<>();
    private final AtomicReference<String> lastApiKey = new AtomicReference<>();

    /** 테스트 클래스의 static 필드에서 바로 쓸 수 있게, 기동 실패를 unchecked 예외로 바꾼다 */
    static FakePremium start() {
        try {
            return new FakePremium();
        } catch (IOException e) {
            throw new UncheckedIOException("가짜 premium 기동 실패", e);
        }
    }

    private FakePremium() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);   // 0 = 빈 포트 아무거나
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());       // 느린 요청이 다른 요청을 막지 않게
        server.createContext("/v1/coins", this::coins);
        server.createContext("/v1/unavailable", this::unavailable);
        server.createContext("/v1/slow", this::slow);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    String lastRequestId() {
        return lastRequestId.get();
    }

    /** premium까지 X-API-Key가 넘어왔는지 (넘어오면 안 됨) */
    String lastApiKey() {
        return lastApiKey.get();
    }

    void stop() {
        server.stop(0);
    }

    private void coins(HttpExchange exchange) throws IOException {
        String requestId = exchange.getRequestHeaders().getFirst("X-Request-Id");
        lastRequestId.set(requestId);
        lastApiKey.set(exchange.getRequestHeaders().getFirst("X-API-Key"));
        if (requestId != null) {
            exchange.getResponseHeaders().add("X-Request-Id", requestId);
        }
        respond(exchange, 200, "application/json", "{\"coins\":[]}");
    }

    private void unavailable(HttpExchange exchange) throws IOException {
        respond(exchange, 503, "application/problem+json",
                "{\"status\":503,\"code\":\"MARKET_DATA_UNAVAILABLE\"}");
    }

    private void slow(HttpExchange exchange) throws IOException {
        try {
            Thread.sleep(SLOW_DELAY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        respond(exchange, 200, "application/json", "{}");
    }

    private static void respond(HttpExchange exchange, int status, String contentType, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
