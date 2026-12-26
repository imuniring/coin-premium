package com.uni.coinpremium.collector.adapter.in.websocket;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * 조각나서 온 메시지를 한 건으로 합친다 (긴 메시지는 여러 조각으로 나뉘어 올 수 있음)
 * - 마지막 조각이 오면 완성된 메시지를, 아직이면 빈 값을 돌려준다
 * - 연결마다 하나씩 만든다: 끊긴 연결의 남은 조각이 새 연결의 메시지와 섞이지 않게
 */
class MessageAssembler {

    private final StringBuilder text = new StringBuilder();
    private final ByteArrayOutputStream binary = new ByteArrayOutputStream();

    Optional<String> addText(CharSequence fragment, boolean last) {
        text.append(fragment);
        if (!last) {
            return Optional.empty();
        }
        String message = text.toString();
        text.setLength(0);
        return Optional.of(message);
    }

    /** 바이트째로 모았다가 마지막에 글자로 바꾼다 (조각마다 바꾸면 중간에 잘린 한글이 깨짐) */
    Optional<String> addBinary(ByteBuffer fragment, boolean last) {
        byte[] bytes = new byte[fragment.remaining()];
        fragment.get(bytes);
        binary.writeBytes(bytes);
        if (!last) {
            return Optional.empty();
        }
        String message = binary.toString(StandardCharsets.UTF_8);
        binary.reset();
        return Optional.of(message);
    }
}
