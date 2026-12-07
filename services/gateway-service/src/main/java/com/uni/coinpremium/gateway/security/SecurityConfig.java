package com.uni.coinpremium.gateway.security;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

/**
 * 공항 비유의 "보안 검색 줄" 설정
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            ApiKeyAuthenticationProvider provider,
                                            ProblemAuthenticationEntryPoint entryPoint) throws Exception {
        ApiKeyAuthenticationFilter apiKeyFilter =
                new ApiKeyAuthenticationFilter(new ProviderManager(provider), entryPoint);

        return http
                // 브라우저 로그인용 기능은 끈다 (API Key로 매 요청 인증하는 API 서버라 필요 없음)
                .csrf(AbstractHttpConfigurer::disable)        // 쿠키 세션이 없으니 CSRF 공격 대상이 아님
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))   // 세션 안 만듦: 매 요청 키로 확인

                // 경로 규칙 (위에서부터 먼저 맞는 규칙 적용)
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()   // 에러 응답 만들기(/error)까지 막으면 404·500이 401로 바뀜
                        .requestMatchers("/actuator/health").permitAll()          // Docker·K8s 상태 확인은 키 없이
                        .anyRequest().authenticated())

                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint))   // 키 없이 /v1 → 401 (같은 모양)
                .addFilterBefore(apiKeyFilter, AuthorizationFilter.class)        // 경로 규칙 검사 전에 키 심사
                .build();
    }
}
