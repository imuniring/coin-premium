package com.uni.coinpremium.gateway.security;

import com.uni.coinpremium.gateway.apikey.ApiKey;
import com.uni.coinpremium.gateway.apikey.ApiKeyLookup;
import com.uni.coinpremium.gateway.apikey.ApiKeys;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;

/**
 * 공항 비유의 "심사관": 원문 키가 진짜이고 지금 쓸 수 있는지 판정한다.
 * 형식 검사 → 지문 → 조회(캐시, 없으면 DB) → 상태(만료·폐기) 순서. 원문은 여기서 지문으로 바뀌고 더 안쪽으로 가지 않는다.
 *
 * 실패 이유는 로그에만 자세히 남기고, 클라이언트에는 하나로 뭉뚱그려 401을 준다
 * (어떤 키가 존재하는지·폐기됐는지를 바깥에 알려 줄 필요가 없음).
 */
@Component
public class ApiKeyAuthenticationProvider implements AuthenticationProvider {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthenticationProvider.class);

    private final ApiKeyLookup lookup;
    private final Clock clock;

    public ApiKeyAuthenticationProvider(ApiKeyLookup lookup, Clock clock) {
        this.lookup = lookup;
        this.clock = clock;
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        String rawKey = (String) authentication.getCredentials();

        if (!ApiKeys.isWellFormed(rawKey)) {
            // 형식이 틀린 값은 무엇이 들어 있을지 몰라 로그에 남기지 않음 (로그 주입 방지)
            log.info("[auth] 인증 실패 - 형식 오류");
            throw new BadCredentialsException("형식 오류");
        }
        String prefix = ApiKeys.prefix(rawKey);   // 이후 로그에는 원문 대신 앞부분만

        ApiKey key;
        try {
            key = lookup.findByHash(ApiKeys.hash(rawKey))   // 캐시 → 없으면 DB
                    .orElseThrow(() -> {
                        log.info("[auth] 인증 실패 - 등록되지 않은 키 prefix={}", prefix);
                        return new BadCredentialsException("등록되지 않은 키");
                    });
        } catch (DataAccessException e) {
            // 캐시에 없는데 DB도 못 봄: 키가 틀린 게 아니라 "확인할 수 없음" → 401이 아니라 503 (막는 쪽, 인증은 fail-open 하지 않음)
            // AuthenticationServiceException = Spring Security의 "시스템 문제로 심사 불가" 신호
            log.warn("[auth] 키 저장소 조회 실패 prefix={} - {}: {}", prefix, e.getClass().getSimpleName(), e.getMessage());
            throw new AuthenticationServiceException("키 저장소 조회 실패", e);
        }

        switch (key.statusAt(clock.instant())) {
            case EXPIRED -> {
                log.info("[auth] 인증 실패 - 만료된 키 prefix={} name={}", prefix, key.name());
                throw new CredentialsExpiredException("만료된 키");
            }
            case REVOKED -> {
                log.info("[auth] 인증 실패 - 폐기된 키 prefix={} name={}", prefix, key.name());
                throw new DisabledException("폐기된 키");
            }
            case ACTIVE -> {
                return ApiKeyAuthenticationToken.authenticated(ApiKeyPrincipal.from(key));
            }
        }
        throw new IllegalStateException("알 수 없는 상태");   // switch가 모든 경우를 다루므로 오지 않음
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return ApiKeyAuthenticationToken.class.isAssignableFrom(authentication);   // 우리 여권만 심사
    }
}
