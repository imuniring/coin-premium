package com.uni.coinpremium.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    @DisplayName("헤더가 없으면 새 ID를 만들어 MDC·응답 헤더·다음 단계로 넘기는 요청 헤더에 넣고, 끝나면 MDC에서 지운다")
    void generatesIdWhenHeaderMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdc = new AtomicReference<>();
        AtomicReference<String> forwarded = new AtomicReference<>();

        // 체인 안(= gateway가 premium으로 넘기는 시점)에서 MDC와 요청 헤더를 잡아 둔다
        filter.doFilter(request, response, (req, res) -> {
            mdc.set(MDC.get(RequestIdFilter.MDC_KEY));
            forwarded.set(((HttpServletRequest) req).getHeader(RequestIdFilter.HEADER));
        });

        assertThat(mdc.get()).isNotBlank();
        assertThat(forwarded.get()).isEqualTo(mdc.get());
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo(mdc.get());
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    @DisplayName("유효한 X-Request-Id 헤더가 있으면 그대로 사용하고 그대로 넘긴다")
    void reusesValidHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER, "abc-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> forwarded = new AtomicReference<>();

        filter.doFilter(request, response,
                (req, res) -> forwarded.set(((HttpServletRequest) req).getHeader(RequestIdFilter.HEADER)));

        assertThat(forwarded.get()).isEqualTo("abc-123");
        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo("abc-123");
    }

    @Test
    @DisplayName("형식이 틀린 헤더는 버리고, 넘기는 요청에는 새 ID 하나만 남긴다")
    void replacesInvalidHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER, "abc\n[ERROR] 가짜 로그");
        request.addHeader("Accept", "application/json");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<HttpServletRequest> seen = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> seen.set((HttpServletRequest) req));

        HttpServletRequest forwarded = seen.get();
        String newId = response.getHeader(RequestIdFilter.HEADER);
        assertThat(newId).matches("[A-Za-z0-9-]{1,64}");
        // gateway가 헤더를 옮겨 담을 때 쓰는 방식(getHeaderNames → getHeaders)으로 확인
        assertThat(Collections.list(forwarded.getHeaderNames()))
                .filteredOn(RequestIdFilter.HEADER::equalsIgnoreCase)
                .hasSize(1);
        assertThat(Collections.list(forwarded.getHeaders(RequestIdFilter.HEADER))).containsExactly(newId);
        assertThat(forwarded.getHeader("Accept")).isEqualTo("application/json");   // 다른 헤더는 그대로
    }
}
