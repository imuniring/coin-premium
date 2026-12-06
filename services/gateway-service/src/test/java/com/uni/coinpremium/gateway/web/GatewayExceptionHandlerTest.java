package com.uni.coinpremium.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;

class GatewayExceptionHandlerTest {

    private final GatewayExceptionHandler handler = new GatewayExceptionHandler();

    @Test
    @DisplayName("연결 거부(premium 꺼짐)는 502 UPSTREAM_UNAVAILABLE")
    void connectionRefusedIs502() {
        ResponseEntity<ProblemDetail> response = handler.handleUpstreamFailure(
                new ResourceAccessException("I/O error", new ConnectException("Connection refused")));

        assertThat(response.getStatusCode().value()).isEqualTo(502);
        assertThat(response.getBody().getProperties()).containsEntry("code", "UPSTREAM_UNAVAILABLE");
    }

    @Test
    @DisplayName("응답 대기 초과(premium 느림)는 504 UPSTREAM_TIMEOUT")
    void readTimeoutIs504() {
        ResponseEntity<ProblemDetail> response = handler.handleUpstreamFailure(
                new ResourceAccessException("I/O error", new HttpTimeoutException("request timed out")));

        assertThat(response.getStatusCode().value()).isEqualTo(504);
        assertThat(response.getBody().getProperties()).containsEntry("code", "UPSTREAM_TIMEOUT");
    }

    @Test
    @DisplayName("연결 대기 초과도 시간 초과이므로 504")
    void connectTimeoutIs504() {
        assertThat(GatewayExceptionHandler.isTimeout(
                new ResourceAccessException("I/O error", new HttpConnectTimeoutException("connect timed out"))))
                .isTrue();
    }
}
