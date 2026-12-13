# 트러블슈팅

| 번호 | 문제 | 분류 |
| --- | --- | --- |
| [001](001-intellij-kotlin-dsl.md) | build.gradle.kts 전체 빨간 줄 (KotlinBuildScript 접근 불가) | 빌드·IDE |
| [002](002-docker-port-conflict.md) | Docker Compose 3306·9092 포트 충돌 | 로컬 인프라 |
| [003](003-same-millisecond-trades.md) | 같은 시각·같은 가격 체결이 중복처럼 보임 | 도메인 |
| [004](004-clock-skew.md) | 체결 시각이 수신 시각보다 미래 | 분산 시스템·시간 |
| [005](005-zombie-connection.md) | 네트워크 단절 시 WebSocket이 멈춘 채 복구 안 됨 | 안정성 |
| [006](006-koreaexim-api-traps.md) | 수출입은행 API 도메인 변경·쉼표 문자열 | 외부 API |
| [007](007-port-8081-in-use.md) | premium-service 기동 시 8081 포트 사용 중 | 로컬 환경 |
| [008](008-new-pc-wsl-setup.md) | 새 PC(WSL)에서 실행이 안 됨 | 개발 환경 |
| [009](009-class-name-collision.md) | 같은 이름의 클래스를 잘못 import | IDE·코드 |
| [010](010-bigdecimal-double-constructor.md) | `new BigDecimal(double)`로 오차 유입 | 금액 정밀도 |
| [011](011-gradle-jvm-vs-toolchain.md) | jOOQ 플러그인이 "JVM 21 이상 필요"로 실패 | 빌드 |
| [012](012-fetchone-test-isolation.md) | 통합 테스트의 fetchOne 유일성과 테스트 독립성 | 테스트 |
| [013](013-zsh-exclamation.md) | 커밋 메시지의 `!` 때문에 zsh 에러 | 개발 환경 |
| [014](014-requestparam-vs-pathvariable.md) | 경로 변수를 `@RequestParam`으로 받음 | 코드 |
| [015](015-try-with-resources-mdc.md) | try-with-resources의 catch에서 MDC가 사라짐 | 로깅 |
| [016](016-squash-merge-branch-conflict.md) | squash merge 후 새 PR에서 충돌 발생 | Git |
| [017](017-ssl-exception-classification.md) | SSL 예외 전체를 영구 실패로 분류해 연결 끊김까지 재시도 안 함 | 코드 |
| [018](018-kafka-outage-blocks-websocket.md) | Kafka 장애 시 WebSocket 수신 스레드 블로킹 | 장애 |
| [019](019-lettuce-command-queue.md) | Lettuce가 끊김 중 명령을 쌓아 두고, 복구 후에도 재연결을 기다림 | 장애 |
| [020](020-dataaccessexception-import.md) | jOOQ·Spring DataAccessException import 혼동 | 코드 |
| [021](021-serviceconnection-precedence.md) | @ServiceConnection이 프록시 주소 설정보다 우선함 | 테스트 |
| [022](022-resync-masks-retry-test.md) | 자가 복구 스케줄러가 재시도 테스트를 가림 | 테스트 |
| [023](023-timestamp-precision.md) | DB(마이크로초)와 Valkey(밀리초) 시각 정밀도 차이 | 코드 |
| [024](024-docker-mount-dir-root.md) | Docker가 없는 마운트 폴더를 root로 만들어 파일을 못 만듦 | 로컬 인프라 |
| [025](025-flagd-host-null.md) | flagd 주소가 null로 들어가 연결 실패가 반복됨 | 설정 |
| [026](026-flagd-startup-logs.md) | 기동할 때마다 flagd 연결 ERROR, 연결 완료 로그가 두 번 | 로깅 |
| [027](027-docs-pr-reverted-test-config.md) | 문서 PR에 옛 테스트 설정이 섞여 들어가 장애 테스트가 깨짐 | Git |
| [028](028-flagd-ready-twice.md) | 핸들러를 provider 등록 전에 달아도 flagd 연결 완료 로그가 두 번 | 로깅 |
| [029](029-flagd-watcher-lost.md) | 플래그 파일을 바꿔도 flagd가 옛날 값으로 답함 (파일 감시 영구 중단) | 로컬 인프라 |
| [030](030-env-missing-newline.md) | .env에 한 줄 추가했는데 환경변수가 없다고 나옴 (마지막 줄 줄바꿈 없음) | 로컬 환경 |
| [031](031-problem-details-handler-order.md) | 잘못된 JSON에 400은 나오는데 code가 없음 (기본 예외 처리기가 먼저 잡음) | Spring MVC |

## 템플릿

```markdown
# 00N. 제목

- 날짜: YYYY-MM-DD
- 관련: PR, ADR

## 증상
## 원인
## 해결
## 배운 점
```
