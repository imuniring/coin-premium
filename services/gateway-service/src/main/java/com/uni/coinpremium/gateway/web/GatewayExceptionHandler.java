package com.uni.coinpremium.gateway.web;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.client.ResourceAccessException;
import com.uni.coinpremium.gateway.apikey.ApiKeyNotFoundException;
import com.uni.coinpremium.gateway.apikey.InvalidApiKeyRequestException;
import com.uni.coinpremium.gateway.ratelimit.RateLimitDecision;
import com.uni.coinpremium.gateway.ratelimit.RateLimitExceededException;
import com.uni.coinpremium.gateway.ratelimit.RateLimitFilter;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * gateway가 직접 만드는 에러 → ProblemDetail 변환
 * 1) 인증 실패 → 401 (ProblemAuthenticationEntryPoint가 여기로 넘김)
 *    인가 실패 → 403 (ProblemAccessDeniedHandler가 여기로 넘김)
 * 2) premium 호출 실패 → 502/504
 * 3) 키 관리 API 요청 오류 → 400, 없는 id → 404
 * 4) 요청 수 한도 초과 → 429 (RateLimitFilter가 여기로 넘김)
 * - gateway는 RestClient로 premium을 부르고, 네트워크 문제(IOException)는 ResourceAccessException으로 감싸져 올라온다
 * - 원인(cause)을 따라가서 시간 초과면 504, 그 밖의 연결 실패면 502
 */
// Spring Boot 기본 에러 처리기(ProblemDetailsExceptionHandler)도 HttpMessageNotReadableException 등을 처리한다.
// 순서를 정하지 않으면 그쪽이 먼저 잡아 code 없는 400("Failed to read request")이 나가므로, 우리 처리기를 맨 앞에 둔다
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class GatewayExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayExceptionHandler.class);

    // AuthenticationException보다 구체적인 타입이라 이쪽이 먼저 잡힌다
    // 401과 달리 WWW-Authenticate를 붙이지 않는다: 키를 바꿔 보내도 해결되지 않음 (잠시 후 같은 키로 다시)
    @ExceptionHandler(AuthenticationServiceException.class)
    public ResponseEntity<ProblemDetail> handleAuthUnavailable(AuthenticationServiceException e) {
        return ResponseEntity.status(ErrorCode.AUTH_UNAVAILABLE.status())
                .body(problem(ErrorCode.AUTH_UNAVAILABLE, "API Key를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요."));
    }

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

    @ExceptionHandler(InvalidApiKeyRequestException.class)
    public ResponseEntity<ProblemDetail> handleInvalidRequest(InvalidApiKeyRequestException e) {
        return ResponseEntity.status(ErrorCode.INVALID_REQUEST.status())
                .body(problem(ErrorCode.INVALID_REQUEST, e.getMessage()));
    }

    // 본문이 JSON이 아니거나, role에 없는 값(예: "SUPER"), 시각 형식이 틀림
    // 예외 메시지에 입력값이 섞여 있을 수 있어 그대로 내보내지 않는다
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleUnreadableBody(HttpMessageNotReadableException e) {
        return ResponseEntity.status(ErrorCode.INVALID_REQUEST.status())
                .body(problem(ErrorCode.INVALID_REQUEST,
                        "요청 본문을 읽을 수 없습니다. JSON 형식, role(CLIENT/ADMIN), expiresAt(ISO-8601 UTC)을 확인해 주세요."));
    }

    // /admin/api-keys/abc/revoke 처럼 id가 숫자가 아님 (입력값 대신 칸 이름만 알려 줌)
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.status(ErrorCode.INVALID_REQUEST.status())
                .body(problem(ErrorCode.INVALID_REQUEST, e.getName() + " 형식이 올바르지 않습니다."));
    }

    @ExceptionHandler(ApiKeyNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleNotFound(ApiKeyNotFoundException e) {
        return ResponseEntity.status(ErrorCode.API_KEY_NOT_FOUND.status())
                .body(problem(ErrorCode.API_KEY_NOT_FOUND, e.getMessage()));
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ProblemDetail> handleRateLimited(RateLimitExceededException e) {
        RateLimitDecision decision = e.decision();
        return ResponseEntity.status(ErrorCode.RATE_LIMITED.status())
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()))   // 표준 헤더: 몇 초 뒤에 다시 보내면 되나
                .header(RateLimitFilter.LIMIT_HEADER, String.valueOf(decision.limit()))
                .header(RateLimitFilter.REMAINING_HEADER, "0")
                .body(problem(ErrorCode.RATE_LIMITED,
                        "요청 한도(" + decision.limit() + "회)를 초과했습니다. " + decision.retryAfterSeconds() + "초 뒤에 다시 시도해 주세요."));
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
