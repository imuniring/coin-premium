package com.uni.coinpremium.gateway.ratelimit;

import com.uni.coinpremium.gateway.apikey.ApiKeyRole;
import com.uni.coinpremium.gateway.security.ApiKeyPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * 경비실 비유의 "출입 횟수 기록 담당": 인증·인가를 통과한 요청만 여기 도착한다.
 * - CLIENT 키 → Valkey에 한 번 세고, 한도 안이면 남은 수를 헤더에 적어 통과 / 넘으면 429
 * - ADMIN 키, 키 없이 들어온 요청(/actuator/health) → 세지 않고 통과
 * - Valkey 오류 → 세지 않고 통과 (fail-open) + 경고 로그 (10초에 한 번, 건수를 합쳐서)
 *
 * @Component를 붙이지 않는다 (ApiKeyAuthenticationFilter와 같은 이유: 검문 줄 밖에도 등록돼 두 번 실행됨)
 */
public class RateLimitFilter extends OncePerRequestFilter {

    public static final String LIMIT_HEADER = "X-RateLimit-Limit";           // 이 창의 한도
    public static final String REMAINING_HEADER = "X-RateLimit-Remaining";   // 이 창에서 더 보낼 수 있는 수

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final RateLimiter rateLimiter;
    private final HandlerExceptionResolver resolver;
    private final Clock clock;
    private final SkipLogThrottle skipLog = new SkipLogThrottle();

    public RateLimitFilter(RateLimiter rateLimiter, HandlerExceptionResolver resolver, Clock clock) {
        this.rateLimiter = rateLimiter;
        this.resolver = resolver;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContextHolderStrategy().getContext().getAuthentication();
        // 인증 단계가 기록해 둔 "누가 보냈나" (키 없이 통과한 경로는 ApiKeyPrincipal이 아님)
        if (!(authentication != null && authentication.getPrincipal() instanceof ApiKeyPrincipal principal)
                || principal.role() == ApiKeyRole.ADMIN) {
            chain.doFilter(request, response);
            return;
        }

        RateLimitDecision decision;
        try {
            decision = rateLimiter.tryAcquire(principal.id());
        } catch (DataAccessException e) {
            // 셀 수 없으면 막지 않고 통과 (요청 수 제한 때문에 서비스 전체가 멈추지 않게)
            // 남은 수를 모르므로 X-RateLimit 헤더도 붙이지 않는다
            long skipped = skipLog.record(clock.instant());
            if (skipped > 0) {
                log.warn("[gateway] 요청 수 제한 건너뜀 (Valkey 오류, 통과시킴) - 지난 경고 이후 {}건, 마지막 apiKeyId={}, {}: {}",
                        skipped, principal.id(), e.getClass().getSimpleName(), e.getMessage());
            }
            chain.doFilter(request, response);
            return;
        }

        if (!decision.allowed()) {
            // premium으로 보내지 않고 여기서 끝냄. 응답 모양은 401·403과 같은 예외 처리기에서 만든다
            resolver.resolveException(request, response, null, new RateLimitExceededException(decision));
            return;
        }

        response.setHeader(LIMIT_HEADER, String.valueOf(decision.limit()));
        response.setHeader(REMAINING_HEADER, String.valueOf(decision.remaining()));
        chain.doFilter(request, response);
    }
}
