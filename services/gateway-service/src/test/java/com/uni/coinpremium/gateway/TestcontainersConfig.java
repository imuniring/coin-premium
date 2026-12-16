package com.uni.coinpremium.gateway;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import java.io.IOException;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.toxiproxy.ToxiproxyContainer;

/**
 * 테스트 실행 시 MariaDB·Valkey 컨테이너를 띄우고 접속 정보를 Spring에 연결 (Flyway가 api_key 테이블 생성)
 * - 이미지 버전은 docker-compose와 동일
 * - 둘 다 Toxiproxy를 거쳐 연결 → 장애 테스트에서 끊김·지연을 주입할 수 있음 (평소엔 그대로 통과, premium과 같은 방식)
 * - @ServiceConnection을 쓰지 않음: 쓰면 컨테이너에 직접 연결돼 Toxiproxy를 우회함 (premium #111)
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfig {

    private static final int VALKEY_PROXY_PORT = 8666;    // Toxiproxy 컨테이너가 미리 열어 두는 포트 중 첫 번째
    private static final int MARIADB_PROXY_PORT = 8667;   // 두 번째

    @Bean
    Network network() {
        return Network.newNetwork();   // 컨테이너끼리 이름(valkey, mariadb)으로 찾을 수 있게 같은 네트워크
    }

    @Bean
    MariaDBContainer mariadb(Network network) {
        return new MariaDBContainer("mariadb:11.8")
                .withNetwork(network)
                .withNetworkAliases("mariadb");
    }

    @Bean
    GenericContainer<?> valkey(Network network) {
        return new GenericContainer<>("valkey/valkey:9.0")
                .withExposedPorts(6379)
                .withNetwork(network)
                .withNetworkAliases("valkey");
    }

    @Bean
    ToxiproxyContainer toxiproxy(Network network) {
        return new ToxiproxyContainer("ghcr.io/shopify/toxiproxy:2.5.0").withNetwork(network);
    }

    /** 장애 테스트에서 주입받아 끊김·지연을 거는 손잡이 */
    @Bean
    Proxy valkeyProxy(ToxiproxyContainer toxiproxy, GenericContainer<?> valkey) throws IOException {
        valkey.start();
        toxiproxy.start();
        ToxiproxyClient client = new ToxiproxyClient(toxiproxy.getHost(), toxiproxy.getControlPort());
        return client.createProxy("valkey", "0.0.0.0:" + VALKEY_PROXY_PORT, "valkey:6379");
    }

    @Bean
    Proxy mariadbProxy(ToxiproxyContainer toxiproxy, MariaDBContainer mariadb) throws IOException {
        mariadb.start();
        toxiproxy.start();   // 이미 떠 있으면 그대로 둠
        ToxiproxyClient client = new ToxiproxyClient(toxiproxy.getHost(), toxiproxy.getControlPort());
        return client.createProxy("mariadb", "0.0.0.0:" + MARIADB_PROXY_PORT, "mariadb:3306");
    }

    /** gateway가 Valkey 대신 Toxiproxy 주소로 연결하게 */
    @Bean
    DynamicPropertyRegistrar valkeyProperties(ToxiproxyContainer toxiproxy, Proxy valkeyProxy) {
        return registry -> {
            registry.add("spring.data.redis.host", toxiproxy::getHost);
            registry.add("spring.data.redis.port", () -> toxiproxy.getMappedPort(VALKEY_PROXY_PORT));
        };
    }

    /** gateway가 MariaDB 대신 Toxiproxy 주소로 연결하게 */
    @Bean
    DynamicPropertyRegistrar mariadbProperties(ToxiproxyContainer toxiproxy, MariaDBContainer mariadb, Proxy mariadbProxy) {
        return registry -> {
            registry.add("spring.datasource.url", () -> "jdbc:mariadb://" + toxiproxy.getHost() + ":"
                    + toxiproxy.getMappedPort(MARIADB_PROXY_PORT) + "/" + mariadb.getDatabaseName());
            registry.add("spring.datasource.username", mariadb::getUsername);
            registry.add("spring.datasource.password", mariadb::getPassword);
        };
    }
}
