package com.uni.coinpremium.collector.config;

import dev.openfeature.contrib.providers.flagd.Config;
import dev.openfeature.contrib.providers.flagd.FlagdOptions;
import dev.openfeature.contrib.providers.flagd.FlagdProvider;
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.OpenFeatureAPI;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Feature Flag 연결 (OpenFeature + flagd, IN_PROCESS 방식)
 * - flagd에서 플래그 정의를 받아 앱 안에서 평가한다
 *   → flagd가 죽어도 마지막으로 받은 값을 유지 (꺼둔 수집이 기본값으로 다시 켜지지 않게)
 * - 시작할 때 flagd가 없어도 기동은 계속하고, 연결 전까지는 코드 기본값으로 평가한다
 */
@Configuration
public class FeatureFlagConfig {

    private static final Logger log = LoggerFactory.getLogger(FeatureFlagConfig.class);

    @Bean
    public Client featureFlagClient(FeatureFlagProperties props) {
        FlagdProvider provider = new FlagdProvider(FlagdOptions.builder()
                .resolverType(Config.Resolver.IN_PROCESS)
                .host(props.host())
                .port(props.port())
                .deadline(2000)   // 초기 연결 대기(ms). 앱 기동 중엔 첫 연결이 1초를 살짝 넘겨 매번 ERROR가 찍혀서 늘림
                .build());

        OpenFeatureAPI api = OpenFeatureAPI.getInstance();

        // 핸들러를 provider 등록 "전에" 단다
        // 등록 시점에 이미 READY면 핸들러가 즉시 한 번 더 실행돼, 연결 완료 로그가 두 번 찍힐 수 있음
        api.onProviderReady(e -> log.info("[flag] flagd 연결 완료 - {}:{}", props.host(), props.port()))
                .onProviderConfigurationChanged(e -> log.info("[flag] 플래그 변경 - {}", e.getFlagsChanged()))
                .onProviderStale(e -> log.warn("[flag] flagd 연결 끊김 - 마지막으로 받은 값으로 평가 중"))
                .onProviderError(e -> log.error("[flag] flagd 연결 실패 - {}", e.getMessage()));

        // 연결을 기다리지 않음: setProviderAndWait는 flagd가 없으면 예외 → 앱 기동 실패
        api.setProvider(provider);
        return api.getClient();
    }

    /** 앱 종료 시 provider 정리 (flagd gRPC 연결 닫기) */
    @PreDestroy
    void shutdown() {
        OpenFeatureAPI.getInstance().shutdown();
    }
}