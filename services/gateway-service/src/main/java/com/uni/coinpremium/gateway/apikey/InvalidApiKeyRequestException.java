package com.uni.coinpremium.gateway.apikey;

/**
 * 키 발급·관리 요청 값이 규칙에 맞지 않음 (이름 비어 있음, 만료 시각이 과거 등) → 400 INVALID_REQUEST
 * 메시지는 클라이언트에 그대로 나가므로 입력값을 넣지 않는다 (어떤 칸이 왜 틀렸는지만)
 */
public class InvalidApiKeyRequestException extends RuntimeException {

    public InvalidApiKeyRequestException(String message) {
        super(message);
    }
}
