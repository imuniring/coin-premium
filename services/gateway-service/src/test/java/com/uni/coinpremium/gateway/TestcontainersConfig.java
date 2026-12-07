package com.uni.coinpremium.gateway;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * 테스트 실행 시 MariaDB 컨테이너를 띄우고 접속 정보를 Spring에 자동 연결 (Flyway가 api_key 테이블 생성)
 * - 이미지 버전은 docker-compose와 동일
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfig {

    @Bean
    @ServiceConnection   // spring.datasource.url·username·password를 컨테이너 값으로 덮어씀
    MariaDBContainer mariadb() {
        return new MariaDBContainer("mariadb:11.8");
    }
}
