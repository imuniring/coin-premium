# 0037. 요청 수 제한: Valkey + Lua 고정 창, 429, Valkey 장애 시 통과

- 상태: 채택
- 날짜: 2026-12-16
- 관련: #125, ADR 0036, ADR 0035, ADR 0034

## 맥락
- ADR 0035·0036으로 "누가 보냈나(인증)"와 "이 경로를 써도 되나(인가)"까지 만들었다.
- CLIENT 키 하나가 요청을 몰아 보내면 premium을 독차지할 수 있다. 키별로 일정 시간에 보낼 수 있는 수를 정한다.
- gateway는 여러 대가 될 수 있으므로(7단계) 숫자는 gateway 메모리가 아니라 공용 저장소에 센다.

## 선택지
**1. 어디에 셀까**: gateway 메모리 / Valkey
**2. 어떻게 셀까**: 고정 창(fixed window) / 미끄러지는 창(sliding window) / 토큰 버킷
**3. 한도를 어떻게 정할까**: 역할별 고정값 / 키마다 다르게(api_key 칸 추가)
**4. 어떤 요청을 셀까**: 인증된 요청 전부(403 포함) / 인가를 통과한 요청만
**5. Valkey가 죽으면**: 전부 거절(fail-closed) / 세지 않고 통과(fail-open)

## 결정
1 Valkey, 2 고정 창, 3 역할별 고정값(CLIENT만, ADMIN 제외), 4 인가 통과한 요청만, 5 fail-open.

**세는 방법** (`RateLimiter` + `resources/ratelimit/fixed-window.lua`)
- 칸 이름 `gateway:rate-limit:{API Key id}` (공용 Valkey라 `gateway:`로 구역을 나눔, 원문 키는 쓰지 않음)
- Lua 스크립트 하나로 Valkey 안에서 한 번에 실행:
  ```
  INCR    → 이번 요청 포함 횟수 (count)
  count가 1이면 PEXPIRE → 창 길이 뒤에 칸이 사라지게 (첫 요청 때만)
  PTTL    → 창 끝까지 남은 시간 (ttl). 만료 없는 칸이면 창을 다시 건다
  return { count, ttl }
  ```
- 창은 그 키의 **첫 요청 시각부터** `gateway.rate-limit.window`(1m). 한도는 `gateway.rate-limit.client-limit`(60).
- 한도를 넘은 요청도 count는 오르지만 만료는 첫 요청 때만 걸어서 창이 늘어나지 않는다.

**필터 위치와 응답** (`RateLimitFilter`, `SecurityConfig`)
```
ApiKeyAuthenticationFilter → AuthorizationFilter → RateLimitFilter → premium 라우팅
   (틀리면 401)                (역할 아니면 403)      (넘으면 429)
```
| 상황 | 응답 | 헤더 |
| --- | --- | --- |
| CLIENT, 한도 안 | premium 응답 그대로 | `X-RateLimit-Limit`, `X-RateLimit-Remaining` |
| CLIENT, 한도 넘음 | 429 `RATE_LIMITED` (ProblemDetail, premium으로 안 보냄) | `Retry-After`(초, 올림), `X-RateLimit-Remaining: 0`, `X-Request-Id` |
| ADMIN, 키 없는 경로(`/actuator/health`) | 세지 않음 | 없음 |
| Valkey 오류(`DataAccessException`) | 세지 않고 통과 + 경고 로그 | 없음 (남은 수를 모름) |

## 이유
**Valkey에 세는 이유**: gateway가 여러 대면 각자 메모리에 세서 한도가 대수만큼 늘어난다. Valkey는 이미 premium·collector가 쓰는 공용 게시판이다.

**Lua로 묶는 이유**: `INCR`과 `PEXPIRE`를 따로 보내면 그 사이에 gateway가 죽었을 때 만료 없는 칸이 남는다. 그 키는 횟수가 줄지 않아 영원히 429를 받는다. Lua는 Valkey 안에서 한 덩어리로 실행돼 그 틈이 없다. 이미 그런 칸이 있으면 PTTL이 음수인 것을 보고 창을 다시 건다.

**고정 창을 고른 이유**: 명령 몇 개와 칸 하나로 끝나 이해·운영이 쉽다. 미끄러지는 창·토큰 버킷은 경계 몰림이 덜하지만 저장할 값과 계산이 늘어난다. 지금 목적(독차지 방지)에는 고정 창으로 충분하다.

**인가 뒤에 두는 이유**: 앞에 두면 403으로 들어가지도 못한 요청이 한도를 깎는다. 401은 누군지 몰라 셀 키도 없다.

**fail-open을 고른 이유**: 요청 수 제한은 보조 장치다. Valkey 하나 때문에 조회 API 전체가 멈추는 것보다, 잠시 한도를 넘는 쪽이 낫다. 인증은 반대로 Valkey에 묶지 않았다 (0036: 인증을 통과시키는 건 위험).

## 결과
검증: `RateLimiterTest`(실제 Valkey: 줄어드는 남은 수, 초과 거절, 키별 분리, 창 끝 뒤 재시작, 만료 없는 칸 복구), `RateLimitTest`(통과 헤더, 429 모양, ADMIN 제외, 403 안 셈, health 안 셈), `RateLimitFilterTest`(Valkey 연결 실패 시 통과).

## 트레이드오프
- **창 경계에서 최대 2배가 몰릴 수 있다.** 창 끝 직전 60번 + 새 창 시작 직후 60번. 독차지 방지 목적에서는 받아들였다.
- **Valkey 장애 동안은 한도가 없다.** 경고 로그로 알아챈다. 장애 동안 요청마다 경고가 찍혀 로그가 많아질 수 있다.
- **Valkey가 응답하지 않으면 요청마다 최대 `spring.data.redis.timeout`(500ms)을 기다린다.** 끊김·지연 시 실제 응답 시간은 5번 조각(Toxiproxy)에서 확인한다.
- **키마다 다른 한도는 없다.** 필요해지면 `api_key`에 칸을 추가한다.
- **Valkey가 죽으면 `/actuator/health`가 DOWN이 된다** (Spring Boot의 Redis 상태 확인). gateway는 요청을 통과시키는데 상태는 DOWN이라 어긋난다. 5번 조각에서 함께 정한다.
