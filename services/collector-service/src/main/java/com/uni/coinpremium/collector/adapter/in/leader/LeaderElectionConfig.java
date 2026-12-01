package com.uni.coinpremium.collector.adapter.in.leader;

import com.uni.coinpremium.collector.adapter.in.collection.CollectionReconciler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Optional;
import java.util.UUID;

@Configuration
public class LeaderElectionConfig {

    @Bean
    LeaderElection leaderElection(StringRedisTemplate redis, LeaderProperties properties,
                                  CollectionReconciler reconciler) {
        // 같은 컴퓨터에서 여러 대 띄워도 구분되도록 호스트 이름 + 임의 값
        String host = Optional.ofNullable(System.getenv("HOSTNAME")).orElse("local");
        String instanceId = host + "-" + UUID.randomUUID().toString().substring(0, 8);

        // 리더 획득/상실은 reconciler에 알려 즉시 상태를 맞춘다 (켤지 끌지는 reconciler가 플래그와 함께 판단)
        return new LeaderElection(redis, properties, instanceId,
                reconciler::leaderGranted,
                reconciler::leaderRevoked);
    }
}
