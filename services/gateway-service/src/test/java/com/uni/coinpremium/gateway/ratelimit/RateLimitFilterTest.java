package com.uni.coinpremium.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.uni.coinpremium.gateway.apikey.ApiKeyRole;
import com.uni.coinpremium.gateway.security.ApiKeyPrincipal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Valkey가 응답하지 않을 때 필터가 요청을 막지 않는지 (부품 검사: Spring 컨텍스트 없이 필터만)
 */
class RateLimitFilterTest {

    private final RateLimiter rateLimiter = mock(RateLimiter.class);
    private final HandlerExceptionResolver resolver = mock(HandlerExceptionResolver.class);
    private final RateLimitFilter filter = new RateLimitFilter(rateLimiter, resolver,
            Clock.fixed(Instant.parse("2026-12-25T00:00:00Z"), ZoneOffset.UTC));

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Valkey 연결 실패면 세지 않고 다음으로 넘긴다 (fail-open, X-RateLimit 헤더 없음)")
    void passesThroughWhenValkeyFails() throws Exception {
        signInAs(ApiKeyRole.CLIENT);
        when(rateLimiter.tryAcquire(anyLong()))
                .thenThrow(new RedisConnectionFailureException("Valkey 연결 실패 (테스트)"));

        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(new MockHttpServletRequest("GET", "/v1/coins"), response, chain);

        assertThat(chain.getRequest()).isNotNull();   // 다음 단계(premium 라우팅)까지 갔다는 뜻
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader(RateLimitFilter.REMAINING_HEADER)).isNull();
    }

    @Test
    @DisplayName("Valkey 장애 중 요청이 몰려도 전부 통과하고, 경고는 10초에 한 줄만 찍는다")
    void logsOnceWhileValkeyFails() throws Exception {
        signInAs(ApiKeyRole.CLIENT);
        when(rateLimiter.tryAcquire(anyLong()))
                .thenThrow(new RedisConnectionFailureException("Valkey 연결 실패 (테스트)"));
        Logger logger = (Logger) LoggerFactory.getLogger(RateLimitFilter.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();   // 찍힌 로그를 목록으로 모아 줌
        logs.start();
        logger.addAppender(logs);

        try {
            for (int i = 0; i < 100; i++) {   // 시계가 멈춰 있으므로 모두 같은 시각의 요청
                MockFilterChain chain = new MockFilterChain();
                filter.doFilter(new MockHttpServletRequest("GET", "/v1/coins"), new MockHttpServletResponse(), chain);
                assertThat(chain.getRequest()).isNotNull();
            }
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.getFirst().getFormattedMessage()).contains("요청 수 제한 건너뜀", "1건");
    }

    /** 인증 필터가 해 주는 일("이번 요청은 이 키가 보냄" 기록)을 테스트에서 대신 한다 */
    private static void signInAs(ApiKeyRole role) {
        ApiKeyPrincipal principal = new ApiKeyPrincipal(7L, "cp_live_test0000", "테스트 키", role);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    }
}
