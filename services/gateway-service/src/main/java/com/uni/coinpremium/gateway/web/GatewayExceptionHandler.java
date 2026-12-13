package com.uni.coinpremium.gateway.web;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.client.ResourceAccessException;

/**
 * gateway가 직접 만드는 에러 → ProblemDetail 변환
 * 1) 인증 실패 → 401 (ProblemAuthenticationEntryPoint가 여기로 넘김)
 *    인가 실패 → 403 (ProblemAccessDeniedHandler가 여기로 넘김)
 * 2) premium 호출 실패 → 502/504
 * - gateway는 RestClient로 premium을 부르고, 네트워크 문제(IOException)는 ResourceAccessException으로 감싸져 올라온다
 * - 원인(cause)을 따라가서 시간 초과면 504, 그 밖의 연결 실패면 502
 */
@RestControllerAdvice
public class GatewayExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayExceptionHandler.class);

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetail> handleAuthenticationFailure(AuthenticationException e) {
        // 키 없이 인증이 필요한 경로에 오면 Spring Security가 InsufficientAuthenticationException을 만든다
        ErrorCode code = e instanceof InsufficientAuthenticationException
                ? ErrorCode.API_KEY_MISSING
                : ErrorCode.API_KEY_INVALID;
        String detail = code == ErrorCode.API_KEY_MISSING
                ? "X-API-Key 헤더가 필요합니다."
                : "유효한 API Key가 아닙니다.";   // 만료·폐기·없음을 구분해 알려 주지 않음 (이유는 서버 로그에)
        return ResponseEntity.status(code.status())
                .header(HttpHeaders.WWW_AUTHENTICATE, "ApiKey header=\"X-API-Key\"")   // 401이면 "어떻게 인증하나"를 알려 주는 표준 헤더
                .body(problem(code, detail));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedException e) {
        // 401과 달리 WWW-Authenticate를 붙이지 않는다: 키를 다시 보내도 결과가 같으므로 "인증 방법" 안내가 의미 없음
        return ResponseEntity.status(ErrorCode.ACCESS_DENIED.status())
                .body(problem(ErrorCode.ACCESS_DENIED, "이 API Key로는 접근할 수 없는 경로입니다."));
    }

    @ExceptionHandler(ResourceAccessException.class)
    public ResponseEntity<ProblemDetail> handleUpstreamFailure(ResourceAccessException e) {
        ErrorCode code = isTimeout(e) ? ErrorCode.UPSTREAM_TIMEOUT : ErrorCode.UPSTREAM_UNAVAILABLE;
        // 원인 클래스까지 남겨야 "꺼져 있었나, 느렸나"를 로그로 구분할 수 있음
        log.warn("[gateway] premium 호출 실패 ({}) - {}: {}",
                code, rootCause(e).getClass().getSimpleName(), rootCause(e).getMessage());
        String detail = code == ErrorCode.UPSTREAM_TIMEOUT
                ? "내부 서비스 응답이 지연되고 있습니다. 잠시 후 다시 시도해 주세요."
                : "내부 서비스에 일시적으로 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.";
        return ResponseEntity.status(code.status()).body(problem(code, detail));
    }

    // 예외 사슬 어딘가에 "시간 초과" 예외가 있으면 504
    // - HttpTimeoutException: JDK HttpClient의 응답 대기 초과 (연결 대기 초과인 HttpConnectTimeoutException도 이 하위 타입)
    // - SocketTimeoutException: 다른 HTTP 클라이언트로 바꿨을 때의 시간 초과
    static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static Throwable rootCause(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t;
    }

    // 모든 에러 응답을 같은 모양으로 (premium과 같은 형식: code 속성)
    private static ProblemDetail problem(ErrorCode code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(code.status(), detail);
        problem.setProperty("code", code.name());
        return problem;
    }
}
