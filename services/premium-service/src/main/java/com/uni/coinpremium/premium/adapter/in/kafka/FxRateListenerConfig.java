package com.uni.coinpremium.premium.adapter.in.kafka;

import com.uni.coinpremium.premium.application.exception.MarketDataUnavailableException;
import org.springframework.boot.kafka.autoconfigure.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * 환율 리스너 전용 컨테이너 설정
 * - 환율은 하루 1회라 건너뛰면 다음 고시까지 옛 값이 남는다 → 저장소 장애는 성공할 때까지 재시도
 * - 시세 리스너는 Boot 기본 팩토리를 그대로 쓴다 (곧 새 값이 덮어쓰므로 재시도 불필요)
 */
@Configuration
public class FxRateListenerConfig {

    public static final String FACTORY = "fxRateListenerFactory";

    @Bean(FACTORY)
    public ConcurrentKafkaListenerContainerFactory<Object, Object> fxRateListenerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<Object, Object> consumerFactory) {
        var factory = new ConcurrentKafkaListenerContainerFactory<Object, Object>();
        configurer.configure(factory, consumerFactory);   // application.yml 컨슈머 설정을 그대로 물려받음
        factory.setCommonErrorHandler(errorHandler());
        return factory;
    }

    private static DefaultErrorHandler errorHandler() {
        // 1초 → 2초 → 4초 … 최대 30초 간격으로, 성공할 때까지 재시도
        ExponentialBackOff backOff = new ExponentialBackOff(1_000L, 2.0);
        backOff.setMaxInterval(30_000L);

        DefaultErrorHandler handler = new DefaultErrorHandler(backOff);
        handler.defaultFalse();   // 기본은 재시도 안 함
        handler.addRetryableExceptions(MarketDataUnavailableException.class);   // 저장소 장애만 재시도
        return handler;
    }
}