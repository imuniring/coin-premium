package com.uni.coinpremium.collector.adapter.in.websocket;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 테스트용 가짜 거래소 (WebSocket 서버, 의존성 추가 없음)
 * JDK에는 WebSocket 서버가 없어서 필요한 만큼만 직접 구현했다: 연결 수락, 메시지 보내기(조각 포함), 끊기
 */
class FakeExchangeServer implements AutoCloseable {

    private static final int CONTINUATION = 0x0;
    private static final int TEXT = 0x1;
    private static final int BINARY = 0x2;
    private static final int CLOSE = 0x8;

    private final ServerSocket server;
    private final BlockingQueue<Connection> connections = new LinkedBlockingQueue<>();

    FakeExchangeServer() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());   // 0 = 빈 포트 아무거나
        Thread.ofVirtual().start(this::acceptLoop);
    }

    URI uri() {
        return URI.create("ws://127.0.0.1:" + server.getLocalPort() + "/");
    }

    /** 다음 연결이 들어올 때까지 기다린다. 시간 안에 안 오면 null */
    Connection awaitConnection(Duration timeout) throws InterruptedException {
        return connections.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Connection connection : connections) {
            connection.drop();
        }
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                handshake(socket);
                connections.add(new Connection(socket));
            } catch (IOException e) {
                // 서버를 닫으면 accept()가 예외로 풀려남 → 반복 조건에서 끝남
            }
        }
    }

    // HTTP 요청으로 시작해 "101 Switching Protocols"로 WebSocket으로 바꾼다 (RFC 6455)
    private static void handshake(Socket socket) throws IOException {
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        while (!request.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n")) {
            int b = socket.getInputStream().read();
            if (b < 0) {
                throw new IOException("연결 요청 도중 끊김");
            }
            request.write(b);
        }
        String key = request.toString(StandardCharsets.US_ASCII).lines()
                .filter(line -> line.toLowerCase().startsWith("sec-websocket-key:"))
                .map(line -> line.substring(line.indexOf(':') + 1).trim())
                .findFirst().orElseThrow(() -> new IOException("Sec-WebSocket-Key 없음"));
        socket.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + acceptKey(key) + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
    }

    private static String acceptKey(String key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(hash);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 클라이언트와 맺은 연결 하나 */
    static class Connection {

        private final Socket socket;

        private Connection(Socket socket) {
            this.socket = socket;
        }

        /** 텍스트 메시지 1건. 여러 개를 넘기면 한 메시지를 그만큼 조각내서 보낸다 */
        void sendText(String... fragments) {
            for (int i = 0; i < fragments.length; i++) {
                sendFrame(i == 0 ? TEXT : CONTINUATION, i == fragments.length - 1,
                        fragments[i].getBytes(StandardCharsets.UTF_8));
            }
        }

        /** 바이너리 메시지 1건 (Upbit 방식). 여러 개를 넘기면 조각내서 보낸다 */
        void sendBinary(byte[]... fragments) {
            for (int i = 0; i < fragments.length; i++) {
                sendFrame(i == 0 ? BINARY : CONTINUATION, i == fragments.length - 1, fragments[i]);
            }
        }

        /** 정상 종료 통보 (code 1000) */
        void sendClose() {
            sendFrame(CLOSE, true, new byte[]{0x03, (byte) 0xE8});
        }

        /** 통보 없이 연결을 끊는다 (네트워크 단절과 비슷한 상황) */
        void drop() {
            try {
                socket.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /** 클라이언트가 보낸 짧은 텍스트 1건을 읽는다 (구독 메시지 확인용) */
        String readText() throws IOException {
            socket.setSoTimeout(5_000);
            DataInputStream in = new DataInputStream(socket.getInputStream());
            in.readUnsignedByte();                             // 종류 (텍스트 하나만 온다고 가정)
            int length = in.readUnsignedByte() & 0x7F;         // 125바이트 이하만 지원
            byte[] mask = in.readNBytes(4);                    // 클라이언트가 보내는 내용은 항상 가려져 있음
            byte[] payload = in.readNBytes(length);
            for (int i = 0; i < payload.length; i++) {
                payload[i] ^= mask[i % 4];
            }
            return new String(payload, StandardCharsets.UTF_8);
        }

        private void sendFrame(int type, boolean last, byte[] payload) {
            if (payload.length > 125) {
                throw new IllegalArgumentException("테스트 서버는 조각당 125바이트까지만 지원");
            }
            try {
                OutputStream out = socket.getOutputStream();
                out.write((last ? 0x80 : 0x00) | type);
                out.write(payload.length);
                out.write(payload);
                out.flush();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
