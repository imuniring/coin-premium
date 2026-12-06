package com.uni.coinpremium.gateway.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 정문에서 요청마다 requestId를 붙인다. (premium RequestIdFilter와 같은 규칙)
 * - 요청 헤더에 유효한 X-Request-Id가 있으면 재사용, 없거나 형식이 틀리면 새로 생성
 * - MDC·응답 헤더에 넣고, premium으로 넘기는 요청 헤더에도 넣는다
 *   → premium이 같은 값을 재사용하므로 두 서비스 로그가 한 ID로 이어진다
 * - gateway에서 거절되는 요청(이후 401·429 등)도 ID가 붙는다
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)   // 다른 필터의 로그에도 ID가 붙도록 가장 먼저 실행
public class RequestIdFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);

    static final String HEADER = "X-Request-Id";
    static final String MDC_KEY = "requestId";

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String requestId = resolve(request.getHeader(HEADER));
        MDC.put(MDC_KEY, requestId);
        response.setHeader(HEADER, requestId);
        long start = System.nanoTime();
        try {
            // 원래 요청 대신 "헤더를 바꿔 끼운 요청"을 넘긴다 → gateway가 이 헤더를 premium에 그대로 전달
            chain.doFilter(new RequestIdRequest(request, requestId), response);
        } finally {
            logAccess(request, response, start);   // MDC를 지우기 전에 남겨야 requestId가 붙음
            MDC.remove(MDC_KEY);
        }
    }

    // 요청 완료 로그: 메시지는 사람이 읽는 용도, key-value는 검색·집계 용도
    private static void logAccess(HttpServletRequest request, HttpServletResponse response, long start) {
        long durationMs = (System.nanoTime() - start) / 1_000_000;
        log.atInfo()
                .addKeyValue("httpMethod", request.getMethod())
                .addKeyValue("path", request.getRequestURI())   // 쿼리 스트링은 제외 (입력값 노출 방지)
                .addKeyValue("status", response.getStatus())
                .addKeyValue("durationMs", durationMs)
                .log("[access] {} {} {} {}ms",
                        request.getMethod(), request.getRequestURI(), response.getStatus(), durationMs);
    }

    private static String resolve(String header) {
        return header != null && VALID.matcher(header).matches()
                ? header
                : UUID.randomUUID().toString();
    }

    /**
     * X-Request-Id 헤더만 정해진 값으로 보이게 하는 요청 포장지.
     * 서블릿 요청의 헤더는 직접 바꿀 수 없어서, 읽는 쪽에 다른 값을 보여 주는 방식으로 바꾼다.
     * gateway는 전달할 헤더를 getHeaderNames()·getHeaders()로 읽으므로 세 메서드를 모두 덮어쓴다.
     */
    static final class RequestIdRequest extends HttpServletRequestWrapper {

        private final String requestId;

        RequestIdRequest(HttpServletRequest request, String requestId) {
            super(request);
            this.requestId = requestId;
        }

        @Override
        public String getHeader(String name) {
            return HEADER.equalsIgnoreCase(name) ? requestId : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return HEADER.equalsIgnoreCase(name)
                    ? Collections.enumeration(List.of(requestId))
                    : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            List<String> names = new ArrayList<>();
            for (String name : Collections.list(super.getHeaderNames())) {
                if (!HEADER.equalsIgnoreCase(name)) {   // 원래 헤더(형식이 틀렸을 수 있음)는 빼고
                    names.add(name);
                }
            }
            names.add(HEADER);                          // 정해진 값의 헤더 하나만 남긴다
            return Collections.enumeration(names);
        }
    }
}
