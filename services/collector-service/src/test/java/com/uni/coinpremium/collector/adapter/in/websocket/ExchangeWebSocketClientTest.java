package com.uni.coinpremium.collector.adapter.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import com.uni.coinpremium.collector.adapter.in.websocket.FakeExchangeServer.Connection;
import com.uni.coinpremium.contract.Exchange;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 거래소 연결의 겉으로 보이는 동작 확인 (가짜 거래소와 실제로 WebSocket 연결)
 * 재연결은 첫 대기가 1~1.2초라 그만큼 기다린다
 */
class ExchangeWebSocketClientTest {

    private static final Duration WAIT = Duration.ofSeconds(5);

    private FakeExchangeServer server;
    private TestClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeExchangeServer();
        client = new TestClient(server.uri());
    }

    @AfterEach
    void tearDown() throws IOException {
        client.shutdown();
        server.close();
    }

    @Test
    @DisplayName("켜면 연결해서 구독 메시지를 보내고, 받은 메시지를 처리한다")
    void subscribesAndReceives() throws Exception {
        Connection connection = connect();

        assertThat(connection.readText()).isEqualTo("subscribe!");
        connection.sendText("체결 1");
        assertThat(client.nextMessage()).isEqualTo("체결 1");
    }

    @Test
    @DisplayName("조각나서 온 텍스트를 한 건으로 합치고, 다음 메시지와 섞이지 않는다")
    void joinsTextFragments() throws Exception {
        Connection connection = connect();

        connection.sendText("{\"price\":", "107", "}");
        connection.sendText("다음");

        assertThat(client.nextMessage()).isEqualTo("{\"price\":107}");
        assertThat(client.nextMessage()).isEqualTo("다음");
    }

    @Test
    @DisplayName("조각난 바이너리는 한글이 중간에 잘려도 깨지지 않는다")
    void joinsBinaryFragments() throws Exception {
        Connection connection = connect();
        byte[] bytes = "비트코인".getBytes(StandardCharsets.UTF_8);   // 한 글자가 3바이트

        connection.sendBinary(Arrays.copyOfRange(bytes, 0, 4), Arrays.copyOfRange(bytes, 4, bytes.length));   // "트" 중간에서 자름

        assertThat(client.nextMessage()).isEqualTo("비트코인");
    }

    @Test
    @DisplayName("처리할 수 없는 메시지 1건은 버리고 연결은 유지한다")
    void survivesBadMessage() throws Exception {
        Connection connection = connect();

        connection.sendText("bad");
        connection.sendText("good");

        assertThat(client.nextMessage()).isEqualTo("good");
    }

    @Test
    @DisplayName("거래소가 종료를 알리고 끊으면 다시 연결해서 이어 받는다")
    void reconnectsAfterClose() throws Exception {
        connect().sendClose();

        Connection second = server.awaitConnection(WAIT);
        assertThat(second).as("재연결").isNotNull();
        second.sendText("재연결 후");
        assertThat(client.nextMessage()).isEqualTo("재연결 후");
    }

    @Test
    @DisplayName("통보 없이 끊겨도 다시 연결한다")
    void reconnectsAfterDrop() throws Exception {
        connect().drop();

        assertThat(server.awaitConnection(WAIT)).as("재연결").isNotNull();
    }

    @Test
    @DisplayName("수집을 끄면 끊겨도 다시 연결하지 않고, 다시 켜면 연결한다")
    void doesNotReconnectWhenDeactivated() throws Exception {
        Connection connection = connect();

        client.deactivate();
        connection.drop();
        assertThat(client.isActive()).isFalse();
        assertThat(server.awaitConnection(Duration.ofSeconds(2))).as("꺼진 뒤 재연결").isNull();

        client.activate();
        assertThat(server.awaitConnection(WAIT)).as("다시 켠 뒤 연결").isNotNull();
    }

    private Connection connect() throws InterruptedException {
        client.activate();
        Connection connection = server.awaitConnection(WAIT);
        assertThat(connection).as("첫 연결").isNotNull();
        return connection;
    }

    /** 받은 메시지를 모아 두는 클라이언트 ("bad"는 처리 실패를 흉내) */
    private static class TestClient extends ExchangeWebSocketClient {

        private final URI uri;
        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();

        TestClient(URI uri) {
            this.uri = uri;
        }

        String nextMessage() throws InterruptedException {
            return messages.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
        }

        @Override
        public Exchange exchange() {
            return Exchange.UPBIT;
        }

        @Override
        protected String name() {
            return "upbit";
        }

        @Override
        protected URI uri() {
            return uri;
        }

        @Override
        protected String subscribeMessage() {
            return "subscribe!";
        }

        @Override
        protected void onMessage(String message, Instant receivedAt) {
            if (message.equals("bad")) {
                throw new IllegalArgumentException("처리할 수 없는 메시지 (테스트)");
            }
            messages.add(message);
        }
    }
}
