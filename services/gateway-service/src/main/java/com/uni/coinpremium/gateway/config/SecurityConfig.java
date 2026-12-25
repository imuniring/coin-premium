package com.uni.coinpremium.gateway.config;

import com.uni.coinpremium.gateway.ratelimit.RateLimitFilter;
import com.uni.coinpremium.gateway.ratelimit.RateLimiter;
import com.uni.coinpremium.gateway.security.ApiKeyAuthenticationFilter;
import com.uni.coinpremium.gateway.security.ApiKeyAuthenticationProvider;
import com.uni.coinpremium.gateway.security.ProblemAccessDeniedHandler;
import com.uni.coinpremium.gateway.security.ProblemAuthenticationEntryPoint;
import jakarta.servlet.DispatcherType;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * 공항 비유의 "보안 검색 줄" 설정
 *
 * security·ratelimit의 부품을 한 줄로 세우는 조립 담당이라 config에 둔다.
 * security에 두면 security → ratelimit → security 로 패키지가 순환한다 (ArchitectureTest가 막음)
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            ApiKeyAuthenticationProvider provider,
                                            ProblemAuthenticationEntryPoint entryPoint,
                                            ProblemAccessDeniedHandler accessDeniedHandler,
                                            RateLimiter rateLimiter,
                                            Clock clock,
                                            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) throws Exception {
        ApiKeyAuthenticationFilter apiKeyFilter =
                new ApiKeyAuthenticationFilter(new ProviderManager(provider), entryPoint);
        RateLimitFilter rateLimitFilter = new RateLimitFilter(rateLimiter, resolver, clock);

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
                        .requestMatchers("/admin/**").hasRole("ADMIN")           // 키 관리 API: ADMIN만 (CLIENT면 403). hasRole은 ROLE_ 를 앞에 붙여 비교
                        .anyRequest().authenticated())

                .exceptionHandling(e -> e
                        .authenticationEntryPoint(entryPoint)          // 누군지 모름(키 없음) → 401
                        .accessDeniedHandler(accessDeniedHandler))     // 누군지 알지만 권한 없음 → 403
                .addFilterBefore(apiKeyFilter, AuthorizationFilter.class)        // 경로 규칙 검사 전에 키 심사
                .addFilterAfter(rateLimitFilter, AuthorizationFilter.class)      // 경로 규칙을 통과한 요청만 센다 (401·403은 여기까지 안 옴)
                .build();
    }
}
