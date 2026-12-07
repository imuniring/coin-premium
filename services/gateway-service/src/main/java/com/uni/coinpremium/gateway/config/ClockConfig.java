package com.uni.coinpremium.gateway.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();   // 만료 판단 등 시각 계산은 UTC (테스트에서는 고정 시계로 바꿔 끼울 수 있음)
    }
}
