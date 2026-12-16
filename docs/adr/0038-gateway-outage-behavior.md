# 0038. gateway 장애 시 동작: Valkey는 통과, DB는 캐시까지만

- 상태: 채택
- 날짜: 2026-12-16
- 관련: #127, ADR 0037, ADR 0035, ADR 0034

## 맥락
- gateway는 요청마다 MariaDB(API Key, 캐시 30초)와 Valkey(요청 수)를 쓰고, premium으로 요청을 넘긴다.
- 셋 중 하나가 끊기거나 느려질 때 어떤 응답이 나가야 하는지 정하고, Toxiproxy로 확인한다 (premium의 #117과 같은 방식).
- 확인 전 문제: 캐시에 없는 키가 DB 장애를 만나면 예상 못 한 500이 나갔다.

## 선택지
**DB 장애 중 캐시에 없는 키**
- A: 401 (확인 못 했으니 거절)
- B: 통과 (fail-open)
- C: 503 (확인할 수 없음, 잠시 후 다시)

## 결정
C. 요약하면:

| 장애 | 동작 | 응답 |
| --- | --- | --- |
| Valkey 끊김·지연 | 요청 수 제한만 건너뛰고 통과 (ADR 0037) | premium 응답, X-RateLimit 헤더 없음. `/actuator/health` UP |
| MariaDB 끊김, 캐시에 있는 키 | 캐시로 확인 | 통과 |
| MariaDB 끊김, 캐시에 없는 키 | 확인 불가 | 503 `AUTH_UNAVAILABLE`, WWW-Authenticate 없음 |
| premium 느림 / 꺼짐 | 대기 한도 후 실패 (ADR 0034) | 504 `UPSTREAM_TIMEOUT` / 502 `UPSTREAM_UNAVAILABLE` |

- `ApiKeyAuthenticationProvider`가 조회 중 `DataAccessException`을 `AuthenticationServiceException`(Spring Security의 "시스템 문제로 심사 불가")으로 바꾸고, `GatewayExceptionHandler`가 503으로 만든다.
- Spring Boot의 Redis 상태 확인은 끈다 (`management.health.redis.enabled: false`).

## 이유
- **401(A)이 아닌 이유**: 키가 틀린 게 아니다. 401을 받은 클라이언트는 키가 잘못됐다고 보고 키를 바꾸거나 사람을 부른다. 503은 "같은 키로 잠시 후 다시"를 뜻한다.
- **통과(B)가 아닌 이유**: 요청 수 제한과 달리 인증은 보안 장치다. 확인 못 한 키를 통과시키면 폐기된 키·아무 문자열도 들어온다.
- **캐시에 있는 키를 통과시키는 이유**: 30초 안에 DB에서 확인한 정보다. 폐기가 최대 30초 늦게 반영되는 건 평소에도 같다 (ADR 0035). DB 장애가 30초 넘게 이어지면 결국 모든 키가 503이 된다.
- **Redis 상태 확인을 끄는 이유**: Valkey가 죽어도 gateway는 정상 응답한다. health가 DOWN이면 Docker·K8s가 멀쩡한 gateway를 재시작한다.

## 결과
검증: `ValkeyOutageTest`(끊김·3초 지연 모두 2초 안에 200, health UP), `MariaDbOutageTest`(캐시 키 200, 새 키 3초 안에 503), 기존 `GatewayRoutingTest`(504)·`GatewayUpstreamDownTest`(502).
gateway 테스트도 premium처럼 Valkey·MariaDB를 Toxiproxy를 거쳐 연결한다 (`TestcontainersConfig`).

## 트레이드오프
- **DB 장애 중에는 처음 오는 클라이언트·재시작 직후 gateway가 모든 키를 503으로 받는다.** 캐시를 길게 하면 버티는 시간은 늘지만 폐기 반영이 그만큼 늦다. 30초를 유지한다.
- **Valkey 지연 동안 요청마다 최대 500ms가 늘어난다.** 대기 한도를 더 줄이면 평소 순간 지연에도 제한이 빠질 수 있다.
- **health가 Valkey 장애를 알려 주지 않는다.** 경고 로그(`요청 수 제한 건너뜀`)로 알아챈다. 모니터링 경보는 7단계에서.
