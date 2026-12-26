package com.uni.coinpremium.collector;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Valkey 주소를 아무것도 없는 포트로 바꿔 리더가 되지 못하게 한다.
 * 그대로 두면 로컬 Valkey에서 리더가 되어, 테스트 중에 진짜 거래소에 연결하고 시세를 수집한다 (#139)
 */
@SpringBootTest(properties = "spring.data.redis.port=1")
class CollectorApplicationTest {

    @Test
    void contextLoads() {
        // Spring 설정이 깨지지 않고 뜨는지만 확인
    }
}
