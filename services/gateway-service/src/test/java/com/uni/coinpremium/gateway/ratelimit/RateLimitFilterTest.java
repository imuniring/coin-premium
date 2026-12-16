package com.uni.coinpremium.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.uni.coinpremium.gateway.apikey.ApiKeyRole;
import com.uni.coinpremium.gateway.security.ApiKeyPrincipal;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
    private final RateLimitFilter filter = new RateLimitFilter(rateLimiter, resolver);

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

    /** 인증 필터가 해 주는 일("이번 요청은 이 키가 보냄" 기록)을 테스트에서 대신 한다 */
    private static void signInAs(ApiKeyRole role) {
        ApiKeyPrincipal principal = new ApiKeyPrincipal(7L, "cp_live_test0000", "테스트 키", role);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));

    }
}