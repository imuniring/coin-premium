# 0036. API Key 인가와 관리: 역할별 403, 관리 API, 첫 ADMIN 키

- 상태: 채택
- 날짜: 2026-12-13
- 관련: #123, ADR 0035, ADR 0034, ADR 0015

## 맥락
- ADR 0035에서 인증(누구인가)까지 만들었다. 키는 DB에 직접 INSERT하고 있었고, 모든 인증된 키가 모든 경로를 쓸 수 있었다.
- 필요한 것: 역할에 따라 경로를 나누는 인가(무엇을 할 수 있는가), 키를 API로 발급·폐기·교체하는 관리 기능.
- 관리 API는 ADMIN 키가 있어야 쓸 수 있는데, 처음에는 ADMIN 키가 없다 (닭과 달걀).

## 선택지
**1. 첫 ADMIN 키를 어떻게 만들까**
- A: 환경변수(`GATEWAY_BOOTSTRAP_ADMIN_KEY`)의 원문을 기동 시 한 번 등록
- B: 기동 인자(`--bootstrap-admin`)로 새 키를 만들어 콘솔에 한 번 출력
- C: 지문을 직접 계산해 SQL로 INSERT

**2. 교체 시 옛 키를 언제 끊을까**
- 바로 / 고정 유예 / 기본 유예 + 요청에서 변경

**3. 여러 gateway에서 폐기를 어떻게 반영할까**
- TTL 대기 / TTL 단축 / Valkey pub/sub로 캐시 제거 알림 / 공용 캐시(Valkey)

## 결정
1-A, 기본 24시간 + 요청에서 0~7일, 지금은 TTL 대기(7단계에서 pub/sub).

**인가 규칙** (`SecurityConfig`, 위에서부터 먼저 맞는 규칙)
```
ERROR 디스패치, /actuator/health → 누구나
/admin/**                        → ROLE_ADMIN
나머지                            → 인증만
```
- 권한 글자는 심사 성공 시 `"ROLE_" + role.name()`으로 만든다 (DB에는 `ADMIN`). `hasRole("ADMIN")`은 `ROLE_ADMIN`과 비교한다.

**401과 403**
| 상황 | 응답 | code | WWW-Authenticate |
| --- | --- | --- | --- |
| 키 없음 | 401 | `API_KEY_MISSING` | 있음 |
| 키 틀림(형식·미등록·만료·폐기) | 401 | `API_KEY_INVALID` | 있음 |
| 키는 유효, 역할이 아님 (CLIENT로 `/admin`) | 403 | `ACCESS_DENIED` | 없음 |
- 익명 요청이 `/admin`에 오면 403이 아니라 401이다. Spring Security가 인가 실패 시 "익명인가"를 보고 401 창구(`AuthenticationEntryPoint`)와 403 창구(`AccessDeniedHandler`)를 나눈다.
- 403도 `GatewayExceptionHandler`에 넘겨 ProblemDetail + code + `X-Request-Id` 모양을 쓴다. 로그에 `prefix·name·role`을 남긴다.

**키 관리 API** (gateway가 직접 응답, premium으로 보내지 않음)
| API | 응답 | 내용 |
| --- | --- | --- |
| `POST /admin/api-keys` | 201 | 원문은 이 응답에 한 번만. `Cache-Control: no-store` |
| `GET /admin/api-keys` | 200 | prefix·name·role·상태. `key_hash`는 조회 칸에서부터 제외 |
| `POST /admin/api-keys/{id}/revoke` | 200 | `revoked_at` 기록 + 이 gateway 캐시 제거. 두 번 보내도 200 |
| `POST /admin/api-keys/{id}/rotate` | 201 | 새 키 원문 한 번 + 옛 키의 새 만료 시각 |
- 상태(ACTIVE/EXPIRED/REVOKED)는 저장하지 않고 `expires_at`·`revoked_at` + 지금 시각으로 계산한다.
- 오류: 입력 값 오류·본문이 JSON이 아님·id가 숫자가 아님 400 `INVALID_REQUEST`(입력값은 응답에 넣지 않음), 없는 id 404 `API_KEY_NOT_FOUND`.
- 지금 요청에 쓰는 ADMIN 키로 자기 자신은 폐기할 수 없다 (400).
- 발급·폐기·교체 로그에 `by=`(요청한 ADMIN의 prefix)를 남긴다.

**교체**
- 같은 이름·역할의 새 키를 만들고, 새 키는 옛 키의 원래 만료 시각을 물려받는다.
- 옛 키 만료 = `min(원래 만료, 지금 + 유예)`. 유예는 `gateway.api-key.rotation.default-grace`(24h), 요청 `graceSeconds`로 0 ~ `max-grace`(7d).
- 새 키 저장과 옛 키 수정은 한 트랜잭션이다. 끝나면 옛 키를 캐시에서 지운다.
- ACTIVE가 아닌 키는 교체하지 않는다 (400).

**첫 ADMIN 키** (`AdminKeyBootstrap`, 기동 시 한 번)
```
환경변수 비어 있음            → 아무것도 안 함
형식 틀림                    → 기동 실패 (메시지에 값 없음)
같은 지문이 DB에 있음          → 건너뜀
유효한 ADMIN 키가 이미 있음    → 건너뜀
그 밖                        → 지문·prefix 저장, "환경변수를 지우세요" 경고 로그
```

## 이유
**첫 ADMIN 키를 환경변수로(A) 하는 이유**
- 서버를 띄우는 사람(`.env`를 만질 수 있는 사람)만 첫 키를 만들 수 있다. "처음 한 번만 발급 API를 열어 두기"는 그 틈에 누구나 ADMIN을 만들 수 있어 택하지 않았다.
- B는 원문이 콘솔 출력·로그 수집·터미널 기록에 남는다. C는 PC마다 지문 계산과 SQL을 손으로 반복해야 한다.
- 원문은 사람이 만들고(`openssl rand`), gateway는 지문만 저장한다. 0035의 "원문은 인증 단계까지만" 원칙이 그대로 유지된다.

**건너뛰는 조건 두 개**
- 유효한 ADMIN이 있으면 건너뛴다: 환경변수를 지우는 걸 잊거나 다른 값으로 바꿔도 두 번째 ADMIN이 몰래 생기지 않는다.
- 같은 지문이 있으면 건너뛴다: 폐기한 bootstrap 키가 재시작만으로 되살아나지 않는다. ADMIN을 모두 잃었다면 새 원문으로 재시작해 복구한다.

**교체에 유예를 두는 이유**
- 옛 키를 바로 끊으면 새 키로 설정을 바꾸는 동안 클라이언트 요청이 실패한다. 유예 동안 두 키가 함께 통과해 끊김 없이 바꾼다 (0035의 "리프레시 토큰 대신 교체").
- `min(원래 만료, 지금 + 유예)`: 교체 때문에 옛 키의 수명이 늘어나지 않게 한다.
- 유출이 의심되면 유예 0으로 교체하거나 폐기한다.

**폐기·교체 후 캐시를 지우는 이유**
- 캐시는 판정이 아니라 키 정보를 기억한다 (0035). DB만 바꾸면 기억된 옛 정보(`revoked_at` 없음, `expires_at` 없음)로 최대 TTL 동안 계속 통과한다. 지우면 다음 요청이 DB에서 새 정보를 읽는다.

**여러 gateway에서 TTL 대기를 유지하는 이유**
- 지금은 gateway가 한 대다. 여러 대 운영은 7단계 범위다.
- 여러 대가 되면 Valkey pub/sub로 "id N 폐기"를 알려 각자 캐시에서 지우고, TTL은 알림을 놓쳤을 때의 안전망으로 둔다.
- 공용 캐시(Valkey)는 인증이 Valkey 상태에 묶인다. 요청 수 제한은 Valkey 장애 시 통과(fail-open)로 하지만, 인증을 통과시키면 위험하므로 택하지 않는다.

## 결과
| 확인 (노트북) | 결과 |
| --- | --- |
| `GATEWAY_BOOTSTRAP_ADMIN_KEY`로 기동 | `[bootstrap] 첫 ADMIN 키 등록 id=2 prefix=cp_live_C3MGh6Y4` |
| ADMIN 키로 `GET /admin/api-keys` | 200, 키 2개 (지문·원문 없음) |
| ADMIN 키로 로컬 개발용 키(id 1) 폐기 | 200 REVOKED |
| 로컬 개발용 키로 `/v1/coins` | 401 |
| DB `api_key` | 원문·상태 칸 없음, id 1 `revoked_at` 기록 |

검증: `AuthorizationTest`(403·401 구분), `ApiKeyAdminApiTest`(발급·목록·폐기 즉시 반영·교체 유예 0/24h·잘못된 요청), `AdminKeyBootstrapTest`(빈 DB에서 등록·건너뛰기·형식 오류). gateway 테스트 61개.

## 트레이드오프
- **다른 gateway에서는 폐기가 최대 TTL(30초) 늦다.** 지금은 한 대라 해당 없음. 여러 대가 되면 pub/sub 알림을 붙인다.
- **이용기관이 자기 키를 직접 교체·폐기할 수 없다.** ADMIN에게 요청해야 한다. 셀프 서비스는 이용기관 계정과 키 소유 관계가 필요해 범위 밖이다.
- **원문 전달은 API 밖의 일이다.** 발급 응답의 원문을 이용기관에 안전하게 전달하는 방법(1회용 비밀 링크 등)은 운영 절차로 남는다.
- **목록은 페이지를 나누지 않는다.** 내부 관리용이라 키가 많지 않다고 봤다. 수백 개를 넘으면 페이지·검색을 붙인다.
- **교체의 캐시 제거는 트랜잭션 커밋 직전이다.** 그 사이 다른 요청이 커밋 전 정보를 다시 기억하면 최대 TTL 늦어질 수 있다. 창이 아주 짧고 유예가 보통 길어 받아들였다.

## 운영 시 주의
- **첫 ADMIN 키 만들기** (원문은 화면에 출력하지 않는다)
  ```bash
  KEY="cp_live_$(openssl rand -base64 32 | tr '+/' '-_' | tr -d '=')"
  echo "${#KEY}"                                   # 51
  [ -n "$(tail -c1 .env)" ] && echo >> .env        # 마지막 줄 줄바꿈 (트러블슈팅 030)
  echo "GATEWAY_BOOTSTRAP_ADMIN_KEY=$KEY" >> .env
  security add-generic-password -a "$USER" -s coin-premium-admin-key -w "$KEY"   # 맥 키체인에 보관
  ```
  gateway를 띄워 등록 로그를 확인한 뒤 `.env`에서 그 줄을 지운다 (`sed -i '' '/^GATEWAY_BOOTSTRAP_ADMIN_KEY=/d' .env`, 맥).
- 키체인에서 꺼내 쓰기: `KEY=$(security find-generic-password -a "$USER" -s coin-premium-admin-key -w)`
- PC마다 DB가 따로라 데스크탑(WSL)도 첫 ADMIN 키를 따로 만든다. 노트북은 완료.
