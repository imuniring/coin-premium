package com.uni.coinpremium.gateway.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 공항 비유의 "검색대 직원": X-API-Key 헤더를 꺼내 심사관에게 넘기고 결과를 기록한다.
 * - 헤더 없음 → 아무것도 안 하고 통과 (익명). 뒤쪽 경로 규칙이 "인증 필요"면 거기서 401
 * - 헤더 있음 → 심사 성공이면 SecurityContext에 기록, 실패면 바로 401
 *
 * @Component를 붙이지 않는다: 붙이면 Spring Boot가 보안 검문 줄 밖에도 한 번 더 등록해 두 번 실행된다.
 * SecurityConfig에서 직접 만들어 검문 줄 안에만 넣는다.
 */
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-API-Key";

    private final AuthenticationManager authenticationManager;
    private final AuthenticationEntryPoint entryPoint;
    private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

    public ApiKeyAuthenticationFilter(AuthenticationManager authenticationManager, AuthenticationEntryPoint entryPoint) {
        this.authenticationManager = authenticationManager;
        this.entryPoint = entryPoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String rawKey = request.getHeader(HEADER);
        if (rawKey == null) {
            chain.doFilter(request, response);   // 키 없음: 판단은 경로 규칙에 맡김 (health는 통과, /v1은 401)
            return;
        }
        try {
            Authentication result = authenticationManager.authenticate(
                    ApiKeyAuthenticationToken.unauthenticated(rawKey));
            SecurityContext context = contextHolder.createEmptyContext();
            context.setAuthentication(result);
            contextHolder.setContext(context);   // 이번 요청 동안 "누가 보냈나" 기록 (요청이 끝나면 지워짐)
        } catch (AuthenticationException e) {
            contextHolder.clearContext();
            entryPoint.commence(request, response, e);   // 틀린 키: 더 안쪽으로 보내지 않고 401
            return;
        }
        chain.doFilter(request, response);
    }
}
