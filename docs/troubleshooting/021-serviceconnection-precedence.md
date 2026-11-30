# 021. @ServiceConnection이 프록시 주소 설정보다 우선함

- 날짜: 2026-11-30
- 관련: #103, ADR 0031

## 증상
테스트 MariaDB를 Toxiproxy 뒤로 옮기고 `mariadbProxy.disable()`로 연결을 끊었는데, DB 장애 테스트가 이상하게 통과했다.

```
[before] history status=200 ... "items":[]       ← DB 조회 성공
[snapshot] 저장 - symbol=BTC, capturedAt=...      ← DB 저장 성공
```

## 원인
- MariaDB 컨테이너 빈에 `@ServiceConnection`이 남아 있었다.
- `@ServiceConnection`은 컨테이너 주소로 접속 정보(`JdbcConnectionDetails`)를 만들고, 이 정보가 `spring.datasource.url` 설정보다 **우선**한다.
- 그래서 `DynamicPropertyRegistrar`로 넣은 Toxiproxy 주소는 무시되고, 앱은 MariaDB에 직접 붙어 있었다.

## 해결
`@ServiceConnection`을 빼고, 프록시 주소만 넣는다.

```java
@Bean
MariaDBContainer mariadb(Network network) {   // @ServiceConnection 없음
    return new MariaDBContainer("mariadb:11.8")
            .withNetwork(network)
            .withNetworkAliases("mariadb");
}

@Bean
DynamicPropertyRegistrar mariadbProperties(ToxiproxyContainer toxiproxy, MariaDBContainer mariadb, Proxy mariadbProxy) {
    return registry -> {
        registry.add("spring.datasource.url", () -> "jdbc:mariadb://" + toxiproxy.getHost() + ":"
                + toxiproxy.getMappedPort(MARIADB_PROXY_PORT) + "/" + mariadb.getDatabaseName());
        registry.add("spring.datasource.username", mariadb::getUsername);
        registry.add("spring.datasource.password", mariadb::getPassword);
    };
}
```

## 배운 점
- 장애 주입 테스트가 예상보다 잘 통과하면, **장애가 실제로 주입됐는지**부터 의심한다. 이번엔 "장애 중인데 저장 성공" 로그가 단서였다.
- 접속 경로는 Flyway 기동 로그(`Database: jdbc:mariadb://...`)의 포트로 확인할 수 있다.