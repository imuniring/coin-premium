# 0035. API Key 인증: 지문(SHA-256) 저장 + Spring Security

- 상태: 채택
- 날짜: 2026-12-08
- 관련: #121, ADR 0034, ADR 0015, ADR 0003

## 맥락
- gateway(ADR 0034)를 세웠지만 누구나 `/v1/**`를 호출할 수 있다. 공개 시세 API여도 **누가 부르는지 알고, 필요하면 막을 수 있어야** 한다.
- 8번 묶음의 목적은 인증·인가 학습이다. 유료 API는 만들지 않는다.
- 이번에는 인증(누구인가)까지만 한다. 역할별 허용(인가, 403)과 키 발급·폐기 API는 다음 이슈에서 한다.

## 선택지
**1. 인증 방식**
- A: API Key (요청마다 헤더에 고정 비밀값)
- B: OAuth 2.0 Client Credentials (인가 서버에서 짧은 토큰을 받아 사용)
- C: HMAC 서명 (키는 보내지 않고 요청 내용의 서명만 보냄, 거래소 방식)

**2. 키를 어떻게 저장할까**
- 원문 / 암호화 / 해시(bcrypt) / 해시(SHA-256)

**3. 어디서 검사할까**
- 직접 만든 서블릿 필터 / Spring Security 필터 체인

**4. 요청마다 DB를 볼까**
- 매번 조회 / 메모리 캐시

## 결정
A, SHA-256, Spring Security, 캐시 30초.

**키와 저장**
- 형식: `cp_live_` + 무작위 32바이트(`SecureRandom`, Base64 URL 43자) = 51자.
- gateway 전용 데이터베이스 `coin_gateway`, 전용 사용자 `gateway`(이 데이터베이스에만 권한). premium의 `coin_premium`과 분리한다.
- `api_key` 테이블에는 **원문이 없다.** `key_hash`(SHA-256 16진수 64자, UNIQUE), `key_prefix`(앞 16자, 로그·목록 표시용), `name`, `role`(CLIENT/ADMIN), `created_at`, `expires_at`(null이면 무기한), `revoked_at`(null이면 유효).
- 원문은 발급 응답으로 한 번만 보여 준다 (발급 API는 다음 이슈).

**검사 흐름**
```
RequestIdFilter (가장 바깥)
→ ApiKeyAuthenticationFilter: X-API-Key 헤더를 꺼냄
    없음 → 그냥 통과 (경로 규칙이 판단)
    있음 → ApiKeyAuthenticationProvider
             isWellFormed → hash → ApiKeyLookup(캐시 → DB) → statusAt(now)
             성공: SecurityContext에 ApiKeyPrincipal(id, prefix, name, role) 기록
             실패: 바로 401
→ 경로 규칙: /actuator/health·ERROR 디스패치는 누구나, 나머지는 인증 필요
→ gateway 라우팅: X-API-Key 헤더를 지우고 premium으로 (RemoveRequestHeader)
```
- 필터는 `@Component`로 등록하지 않는다. 붙이면 Spring Boot가 보안 필터 체인 밖에도 등록해 두 번 실행된다.
- 세션·CSRF·폼 로그인·HTTP Basic은 끈다. 매 요청 키로 인증하는 API 서버라 쓰지 않는다.

**401 응답** (ProblemDetail + code, ADR 0015 형식)
| 상황 | 결정하는 곳 | code | 서버 로그 |
| --- | --- | --- | --- |
| 헤더 없음 | 경로 규칙 | `API_KEY_MISSING` | 없음 |
| 형식 오류 | 필터(Provider 판정) | `API_KEY_INVALID` | `형식 오류` (값은 남기지 않음) |
| 미등록 | 〃 | `API_KEY_INVALID` | `등록되지 않은 키 prefix=...` |
| 만료 | 〃 | `API_KEY_INVALID` | `만료된 키 prefix=... name=...` |
| 폐기 | 〃 | `API_KEY_INVALID` | `폐기된 키 prefix=... name=...` |
- 401에는 `WWW-Authenticate: ApiKey header="X-API-Key"`와 `X-Request-Id`를 붙인다.
- 응답은 `AuthenticationEntryPoint`가 직접 쓰지 않고 MVC 예외 처리(`GatewayExceptionHandler`)에 넘긴다. 502·504와 같은 모양을 쓰기 위해서다.

**캐시** (`ApiKeyLookup`, Caffeine)
- 지문 → 키 정보(`Optional<ApiKey>`)를 `gateway.api-key.cache-ttl`(30초) 동안 기억, 최대 1만 건.
- "없음"도 기억한다. DB 조회 실패는 기억하지 않는다.

## 이유
**API Key(A)를 고른 이유**
- 공개 시세 조회 API라 "누가 부르는지 알고, 막을 수 있으면" 충분하다. 개발자 대상 공개 API는 지금도 대부분 이 방식이다.
- B(OAuth)는 인가 서버(Keycloak 등)가 하나 더 필요하고, 클라이언트는 토큰을 받고 갱신하는 절차가 생긴다. 사람 사용자가 없는 이 서비스에는 무겁다. 대신 인증기만 바꿔 끼울 수 있게 Spring Security 구조로 만들었다 (아래).
- C(HMAC)는 키가 오가지 않아 가장 안전하지만, 클라이언트가 서명을 직접 만들어야 한다. 주문처럼 변조되면 안 되는 요청에 맞다.

**원문 대신 SHA-256 지문을 저장하는 이유**
- DB가 털려도 공격자 손에는 지문만 남는다. 해시는 되돌릴 수 없고(계산 중 정보가 버려짐), 지문을 키 자리에 넣으면 gateway가 "지문의 지문"을 떠서 비교하므로 통과하지 못한다.
- 암호화는 열쇠가 있으면 되돌릴 수 있다. 열쇠도 서버에 있어야 하니, 서버가 털리면 같이 털린다.
- **bcrypt가 아닌 이유**: bcrypt는 사람이 만든 비밀번호를 "찍어 맞히기"로부터 지키려고 일부러 느리게 만든 해시다. API Key는 컴퓨터가 만든 무작위 32바이트라 경우의 수가 2^256이어서 빠른 해시로도 찍어 맞힐 수 없다. 반대로 요청마다 해시를 떠야 하므로 bcrypt(수십~수백 ms)는 모든 호출을 느리게 만든다.

**401을 하나로 뭉뚱그리는 이유**
- "폐기됨"·"만료됨"을 알려 주면, 훔친 키 목록을 시험하는 쪽에 "어느 키가 실제로 존재했는지"를 알려 주게 된다. 정확한 이유는 서버 로그에 남기고, 사용자는 `X-Request-Id`로 문의한다.

**Spring Security를 쓴 이유**
- 꺼내는 일(필터)과 판정하는 일(Provider)이 나뉘어 있어, OAuth(JWT)를 붙일 때 이 둘만 추가하고 경로 규칙·SecurityContext·401 처리는 그대로 쓴다.
- 다음 이슈의 인가(역할별 경로 허용)와 요청 수 제한이 SecurityContext의 `ApiKeyPrincipal`을 그대로 쓴다.

**원문은 인증 단계까지만**
- 원문이 지나가는 길을 짧게 만든다. 저장소(`ApiKeyRepository`)에는 원문을 받는 메서드가 없고, premium으로는 `X-API-Key` 헤더를 넘기지 않는다. 로그에는 앞 16자만 쓴다. `IssuedKey.toString()`도 원문을 숨긴다.

**캐시를 둔 이유**
- 키 정보는 발급 후 거의 바뀌지 않는데, 캐시가 없으면 모든 요청이 DB를 거친다. 캐시는 DB가 잠깐 느려질 때도 이미 기억한 키의 요청을 지켜 준다.

## 결과
| 확인 | 결과 |
| --- | --- |
| 개발용 키(DB에는 지문만 INSERT)로 `GET :8083/v1/coins` | 200 |
| 키 없이 | 401 `API_KEY_MISSING` |
| `X-API-Key: hello` | 401 `API_KEY_INVALID` |
| 만료·폐기·미등록 키 | 401 `API_KEY_INVALID` |
| 키 없이 `/actuator/health` | 200 |
| premium이 받은 요청의 `X-API-Key` | 없음 |
| DB `api_key`의 모든 칸 | 원문 없음 |

검증: 수동 확인 (curl) + `ApiKeyAuthenticationTest`(실제 gateway + MariaDB Testcontainers + 가짜 premium), `ApiKeyRepositoryTest`, `ApiKeyLookupTest`(mock 저장소 + 가짜 시계), `ApiKeysTest`, `ApiKeyTest`.

## 트레이드오프
- **같은 키가 매 요청 헤더에 실려 다닌다.** API Key 방식의 가장 큰 약점이다. 한 번 새면 폐기할 때까지 쓸 수 있다. HTTPS(배포 단계), 로그에 앞부분만, 즉시 폐기·교체(다음 이슈)로 보완한다. 더 강하게 막아야 하면 OAuth(짧은 토큰)나 HMAC 서명으로 바꾼다.
- **폐기는 최대 30초 늦게 반영된다.** 캐시에 기억이 남아 있는 동안은 DB의 `revoked_at`을 보지 못한다. 만료는 기억한 `expires_at`으로 요청마다 판단하므로 늦어지지 않는다. 공개 시세 API에서 샌 키가 30초 더 사는 피해보다, 모든 요청이 DB를 거치는 부담이 크다고 봤다. 더 빨라야 하면 TTL을 줄이거나, 폐기 시 모든 gateway의 캐시를 지우는 알림(Valkey 등)을 검토한다.
- **DB 장애 중에는 캐시에 없는 키가 인증되지 않는다.** 응답 모양은 장애 테스트 이슈에서 확인한다.

## 고려했으나 택하지 않은 것: 리프레시 토큰
리프레시 토큰은 노출을 나누려는 장치다. 매 요청에 실리는 액세스 토큰은 짧게 만들고, 오래가는 리프레시 토큰은 토큰을 다시 받을 때만 보내서 자주 노출되는 값이 금방 쓸모없어지게 한다.

API Key는 오래가는 비밀값을 매 요청에 직접 보내는 방식이라, 여기에 리프레시 토큰을 더하면 오래가는 비밀값이 하나 더 생길 뿐 노출은 줄지 않는다. 노출을 줄이려고 키로 짧은 토큰을 받게 바꾸면 그것이 OAuth Client Credentials이고, 그 흐름에서도 클라이언트가 비밀값을 직접 갖고 있으므로 RFC 6749는 리프레시 토큰을 발급하지 말라고 권한다. 리프레시 토큰은 비밀값을 갖고 있지 않은 쪽(사람이 로그인한 앱)을 위한 장치다.

그래서 리프레시 토큰 대신 **교체(rotation)** 를 쓴다. 새 키를 발급하고 옛 키는 유예 기간 뒤 만료시켜, 서비스를 끊지 않고 키를 바꾼다 (다음 이슈).

## 운영 시 주의
- **기존 MariaDB 볼륨에서는 init 스크립트가 자동 실행되지 않는다.** `/docker-entrypoint-initdb.d`는 볼륨이 처음 만들어질 때 한 번만 돈다. 스크립트가 생기기 전부터 볼륨을 쓰던 PC(노트북·데스크탑)는 한 번 직접 실행한다.
  ```bash
  docker compose up -d mariadb   # GATEWAY_DB_PASSWORD 반영
  docker exec coin-mariadb bash /docker-entrypoint-initdb.d/01-gateway-db.sh
  ```
- `.env`에 `GATEWAY_DB_PASSWORD`를 추가할 때 마지막 줄 줄바꿈을 확인한다 (트러블슈팅 030).
- 컨테이너 안에서 SQL을 흘려 넣을 때 `-p`만 쓰면 SQL 첫 줄을 비밀번호로 읽는다. 컨테이너의 환경변수로 넘긴다.
  ```bash
  docker exec -i coin-mariadb bash -c 'mariadb -ugateway -p"$GATEWAY_DB_PASSWORD" coin_gateway' <<'SQL'
  ...
  SQL
  ```
