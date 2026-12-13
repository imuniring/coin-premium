package com.uni.coinpremium.gateway.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * 공항 비유의 "탑승구 직원": 여권(인증)은 통과했지만 이 탑승권(역할)으로는 못 들어가는 구역 → 403
 * 401 창구(ProblemAuthenticationEntryPoint)와 같은 방식으로 GatewayExceptionHandler에 넘겨 같은 모양의 응답을 만든다.
 *
 * Spring Security는 인가 실패 시 "누군지 아는가"로 나눈다
 * - 익명(키 없음) → 401 창구 (먼저 신원을 밝혀라)
 * - 인증됨(키 유효) → 여기, 403 (누군지는 알지만 안 된다)
 */
@Component
public class ProblemAccessDeniedHandler implements AccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemAccessDeniedHandler.class);

    private final HandlerExceptionResolver resolver;

    public ProblemAccessDeniedHandler(@Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) {
        this.resolver = resolver;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException exception) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof ApiKeyPrincipal principal) {
            // 403은 키가 진짜라서 누가 시도했는지 남길 수 있다 (원문 대신 prefix·name)
            log.info("[authz] 권한 없음 path={} prefix={} name={} role={}",
                    request.getRequestURI(), principal.prefix(), principal.name(), principal.role());
        }
        resolver.resolveException(request, response, null, exception);
    }
}