package com.uni.coinpremium.gateway.ratelimit;

/**
 * 한도를 넘었다는 신호. 필터가 만들어 예외 처리기(GatewayExceptionHandler)로 넘기면 429 응답이 된다
 * Retry-After 등을 만들 수 있게 판정 결과를 그대로 들고 간다
 */
public class RateLimitExceededException extends RuntimeException {

    private final transient RateLimitDecision decision;

    public RateLimitExceededException(RateLimitDecision decision) {
        super("rate limit exceeded");
        this.decision = decision;
    }

    public RateLimitDecision decision() {
        return decision;
    }
}
