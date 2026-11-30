# 004. 저장소 장애 대응: Valkey·MariaDB 장애 주입

- 날짜: 2026-11-27 ~ 2026-11-30
- 관련: #93, #97, #99, #103, ADR 0029, ADR 0030, ADR 0031

## 요약
| 장애 | 항목 | Before | After |
| --- | --- | --- | --- |
| Valkey 응답 없음 | 김프 조회 API | 60초 후 500 | 0.51초, 200 + `stale: true` |
| Valkey 연결 끊김 | 김프 조회 API | 60초 후 500 | 0.51초, 200 + `stale: true` |
| Valkey 장애 중 환율 이벤트 | Valkey 환율 반영 | 유실 (다음 고시까지 옛 환율) | 복구 약 6초 후 반영 (최대 약 30초) |
| Valkey 환율 키 유실 | 김프 조회 API | 다음 영업일까지 503 | 1분 안에 DB 이력에서 복구 |
| MariaDB 연결 거부 | 김프 추이 API | 0.6초, 500 (`code` 없음) | 0.8초, 503 `HISTORY_UNAVAILABLE` |
| MariaDB 응답 없음 | 김프 추이 API | 60초+ 무응답 | 3.2초, 503 `HISTORY_UNAVAILABLE` |
| MariaDB 응답 없음 | 스냅샷 한 회차 | 70초+ (무한 대기) | 3.2초 |
| MariaDB 장애 | 실시간 김프 조회 | 200 | 200 (영향 없음) |

## 방법
- 통합 테스트에서 Valkey·MariaDB 앞에 Toxiproxy를 두고 장애를 주입한다 (`TestcontainersConfig`).
- 장애 종류
  - **응답 없음**: `timeout` toxic, 값 0 (연결은 유지하되 응답을 보내지 않음, `docker pause`와 같은 상황)
  - **연결 끊김·거부**: `proxy.disable()` (`docker stop`과 같은 상황)
- API 응답 시간은 테스트에서 JDK `HttpClient` 요청 전후 `System.nanoTime()`으로 잰다.
- Before 측정은 목표 기준(응답 시간·상태 코드)으로 테스트를 먼저 쓰고, 수정 전 코드에서 실패한 값을 기록했다. 응답이 끝나지 않는 경우를 대비해 HTTP 요청 60초, 스냅샷 70초에서 측정을 끊었다.

| 테스트 | 시나리오 |
| --- | --- |
| `ValkeyOutageTest` | Valkey 응답 없음·연결 끊김, 마지막 값 없음, 환율 이벤트 재시도, 환율 유실·오래됨 복구 |
| `MariaDbOutageTest` | MariaDB 연결 거부·응답 없음 × 실시간 조회·추이 API·스냅샷 |

## Valkey 장애 (#93)
- Before: Lettuce 명령 응답 대기 기본값 60초. 끊김 중 명령이 대기열에서 기다리다 실패 (트러블슈팅 019)
- After: 명령 응답 500ms, 연결 맺기 1초 + 인스턴스별 마지막 김프를 `stale: true`로 응답

| 시나리오 | Before | After |
| --- | --- | --- |
| `pause` (응답 없음) | 60초, 500 | 0.51초, 200 |
| `stop` (연결 끊김) | 60초, 500 | 0.51초, 200 |

## Valkey 장애 중 환율 이벤트 (#97)
- Before: 리스너가 저장 실패를 삼키고 offset 커밋 → 이벤트 유실
- After: 저장소 장애만 백오프 재시도 (1초에서 2배씩, 최대 30초)

장애 8초 유지 후 복구한 로그:

```
22:31:10.291  [kafka] 환율 저장소 장애 - 재시도 예정       (1차)
22:31:11.304  Seeking to offset 0 ...                     (1초 후 되감기)
22:31:11.316  [kafka] 환율 저장소 장애 - 재시도 예정       (2차)
22:31:13.345  [kafka] 환율 저장소 장애 - 재시도 예정       (3차, 2초 후)
22:31:17.390  [kafka] 환율 저장소 장애 - 재시도 예정       (4차, 4초 후)
              (테스트가 Valkey 복구, 약 22:31:18.3)
22:31:19.082  Reconnected to localhost/...                (Lettuce 재연결)
22:31:25.511  [kafka] 환율 반영 - rate=1390               (8초 대기 후 성공)
```

- 재시도 간격이 1 → 2 → 4 → 8초로 늘어난다.
- Lettuce 재연결(19.08초) 뒤 다음 재시도 차례(25.48초)까지 약 6초를 기다렸다. 최대 간격이 30초라 최악의 경우 복구 후 약 30초 늦게 반영된다.
- 장애 중에도 DB 이력에는 즉시 저장된다 (저장 순서 DB → Valkey).

## Valkey 환율 유실 (#99)
- Before: Valkey 데이터가 사라지면 collector가 같은 날짜 환율을 다시 발행하지 않아 다음 영업일까지 전 코인 503
- After: 1분마다 DB 이력 최신 환율과 비교해 Valkey가 비었거나 오래됐으면 다시 채움

```
[fx-resync] Valkey 환율 복구 (오래됨) - rate=1410.0000, publishedAt=...
[fx-resync] Valkey 환율 복구 (없음) - rate=1400.0000, publishedAt=...
```

## MariaDB 장애 (#103)
- Before: 드라이버 쿼리 응답 대기(`socketTimeout`) 기본값 0(무한), DB 예외 핸들러 없음
- After: 쿼리 응답 3초, 커넥션 획득 1초, 연결 맺기 1초 + 503 `HISTORY_UNAVAILABLE`

Before 측정 원본:

```
[before] history status=500, elapsed=PT0.607S, body={"timestamp":"...","status":500,"error":"Internal Server Error","path":"/v1/coins/BTC/premium/history"}
[before] snapshot elapsed=PT0.097S
[before] history(hang) status=-1, elapsed=PT1M0.005S      (60초 안에 응답 없음)
[before] snapshot(hang) 70초 안에 끝나지 않음
```

timeout 설정 직후 (에러 응답 수정 전):

```
[before] history(hang) status=500, elapsed=PT3.038S
[before] snapshot(hang) elapsed=PT3.030S
```

- 연결 거부는 수정 전에도 빠르게 실패했다. 무한 대기는 응답 없음 장애에서만 생긴다.
- 응답 없음에서 스냅샷 한 회차는 "코인 수 × 3초"다. 측정 때는 ETH 시세를 넣지 않아 BTC 한 건만 DB에 갔다.

## 남은 과제
- stale 값의 최대 나이 한도 (ADR 0029)
- 코인이 20개를 넘으면 DB 응답 없음 장애에서 스냅샷 한 회차가 1분을 넘길 수 있음 (ADR 0031)
- 6단계 K8s에서 Valkey 영속성(PVC) 설정 (ADR 0030)
