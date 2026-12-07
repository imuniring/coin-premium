package com.uni.coinpremium.gateway.security;

import java.util.Collection;
import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * 공항 비유의 "여권"
 * - 심사 전: 원문 키만 들어 있음 (unauthenticated)
 * - 심사 후: 누가 보냈는지(principal)와 역할(ROLE_CLIENT 등)이 들어 있고, 원문은 지움 (authenticated)
 */
public final class ApiKeyAuthenticationToken extends AbstractAuthenticationToken {

    private final ApiKeyPrincipal principal;
    private String rawKey;   // 심사 전에만 있음, 심사 후 null

    private ApiKeyAuthenticationToken(String rawKey, ApiKeyPrincipal principal,
                                      Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.rawKey = rawKey;
        this.principal = principal;
        setAuthenticated(principal != null);
    }

    /** 검색대 직원(필터)이 헤더에서 꺼낸 원문으로 만드는 "심사 전 여권" */
    public static ApiKeyAuthenticationToken unauthenticated(String rawKey) {
        return new ApiKeyAuthenticationToken(rawKey, null, List.of());
    }

    /** 심사관(Provider)이 통과시킨 "도장 찍힌 여권" (원문 없음) */
    public static ApiKeyAuthenticationToken authenticated(ApiKeyPrincipal principal) {
        return new ApiKeyAuthenticationToken(null, principal,
                List.of(new SimpleGrantedAuthority("ROLE_" + principal.role().name())));
    }

    @Override
    public Object getCredentials() {
        return rawKey;
    }

    @Override
    public ApiKeyPrincipal getPrincipal() {
        return principal;
    }

    @Override
    public void eraseCredentials() {
        super.eraseCredentials();
        rawKey = null;   // 심사가 끝나면 원문을 들고 다니지 않음
    }
}
