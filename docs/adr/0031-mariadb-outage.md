# 0031. MariaDB 장애 대응: 쿼리 timeout과 이력 API 503

- 상태: 채택
- 날짜: 2026-11-30
- 관련: #103, ADR 0015, ADR 0022, ADR 0027

## 맥락
- MariaDB는 이력을 담당한다: 1분 스냅샷, 김프 추이 API, 환율 이력, 공백 보정. 실시간 조회는 Valkey만 쓴다 (ADR 0022).
- 테스트 MariaDB를 Toxiproxy 뒤에 두고 장애를 주입해 보니:
    - **연결 거부**: 빠르게 실패하지만, 추이 API가 약속된 형식(ProblemDetail + `code`, ADR 0015)이 아닌 Spring 기본 500을 응답했다. DB 예외 핸들러가 없었다.
    - **응답 없음**: 추이 API는 60초 넘게 무응답, 스냅샷 한 회차는 70초 넘게 끝나지 않았다.
- 원인은 MariaDB 드라이버의 쿼리 응답 대기(`socketTimeout`) 기본값 0(무한)이다. 커넥션 풀(Hikari)의 커넥션 획득 대기도 기본 30초다.

## 선택지
쿼리 대기 상한
- A: 드라이버 `socketTimeout`으로 전체 쿼리에 상한
- B: 쿼리마다 `queryTimeout` 지정

## 결정
A. 그리고 이력 저장소 장애를 503으로 응답한다.

**1. timeout**
| 설정 | 값 | 기본값 | 역할 |
| --- | --- | --- | --- |
| `hikari.connection-timeout` | 1초 | 30초 | 풀에서 커넥션 얻기 대기 |
| `hikari.validation-timeout` | 0.5초 | 5초 | 커넥션 유효성 검사 대기 |
| 드라이버 `connectTimeout` | 1초 | - | DB와 연결 맺기 대기 |
| 드라이버 `socketTimeout` | 3초 | 0 (무한) | 쿼리 응답 대기 |

**2. 에러 응답**
- 어댑터에서 Spring `DataAccessException`을 `HistoryUnavailableException`으로 바꿔 올린다.
- 핸들러가 503 + `code: HISTORY_UNAVAILABLE`로 응답한다.

## 이유
- B의 `queryTimeout`은 서버에 취소 요청을 보내는 방식이라, 네트워크가 응답하지 않는 상황에서는 취소 요청도 막힐 수 있다. 소켓 수준의 상한이 확실하다.
- 현재 쿼리(스냅샷 INSERT, 추이 집계, 환율 이력)는 정상 시 수십 ms다. 3초면 여유가 충분하다.
- 에러 코드를 `DATABASE_UNAVAILABLE`이 아닌 `HISTORY_UNAVAILABLE`로 했다. 클라이언트는 저장소 기술이 아니라 "추이 데이터를 지금 못 준다"는 의미만 알면 된다. 시세 저장소 장애(`MARKET_DATA_UNAVAILABLE`)와 짝을 이룬다.
- Spring Boot는 jOOQ 예외를 `org.springframework.dao.DataAccessException`으로 번역해 던지므로 이쪽을 잡는다 (트러블슈팅 020).

## 결과
| 장애 | 항목 | Before | After |
| --- | --- | --- | --- |
| 연결 거부 | 실시간 조회 | 200 | 200 |
| | 추이 API | 0.6초, 500 (`code` 없음) | 0.8초, 503 `HISTORY_UNAVAILABLE` |
| | 스냅샷 한 회차 | 0.1초 | 0.1초 |
| 응답 없음 | 추이 API | 60초+ 무응답 | 3.2초, 503 |
| | 스냅샷 한 회차 | 70초+ (무한 대기) | 3.2초 |

검증: `MariaDbOutageTest` (Toxiproxy `disable`·`timeout`)

## 트레이드오프
- 3초를 넘는 정상 쿼리도 끊긴다. 4단계 배치처럼 무거운 집계가 생기면 해당 쿼리만 따로 조정한다.
- 응답 없음 장애에서 스냅샷 한 회차는 "코인 수 × 3초"가 걸린다. 코인이 20개를 넘으면 1분 주기를 넘길 수 있어, 그때 코인별 병렬 저장이나 회차 전체 상한을 검토한다.
- DB 장애 중 생긴 스냅샷 공백은 복구 후 공백 보정(ADR 0027)이 채운다. 장애 중에는 추이 API로 최근 구간을 볼 수 없다.