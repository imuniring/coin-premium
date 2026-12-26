# coin-premium

멀티 거래소 실시간 시세를 수집해 **김치프리미엄**을 계산·제공·기록하는 MSA 서비스입니다.

> 국내 거래소(Upbit) 원화 가격과 해외 거래소(Binance) USDT 가격, 공식 환율(한국수출입은행)을 실시간으로 모아
> `김프(%) = (국내 가격 ÷ (해외 가격 × 환율) − 1) × 100` 을 계산합니다.

## 아키텍처

```mermaid
flowchart LR
    USER[클라이언트] -->|"X-API-Key"| GW["gateway<br/>인증·요청 수 제한"]
    GW --> PRE["premium<br/>김프 계산·조회·저장"]

    UP[Upbit] & BN[Binance] -->|체결 WebSocket| COL["collector<br/>시세·환율 수집"]
    EX[수출입은행] -->|환율| COL
    COL --> K[(Kafka)] --> PRE

    PRE <--> V[("Valkey<br/>최신 시세")]
    PRE <--> DB[("MariaDB<br/>김프 이력")]
```

- 수집과 계산은 Kafka로만 이어져, 한쪽이 멈춰도 다른 쪽은 계속 돕니다.
- collector와 premium은 헥사고날(포트·어댑터) 구조이며, ArchUnit 테스트로 의존 규칙을 강제합니다.
- Valkey는 최신 시세 말고도 리더 선출, 스케줄러 락, 요청 수 세기에 함께 씁니다.
- **[눌러 보는 구조와 흐름](https://imuniring.github.io/coin-premium/architecture/flow.html)**: 시세 수집, API 요청, 장애 상황을 한 단계씩 따라가기
- 자세한 그림과 흐름: [아키텍처 개요](docs/architecture/overview.md)

## 주요 성과

장애를 직접 일으켜 전후를 측정했습니다. 방법과 원본 데이터는 [성능·장애 실험](docs/performance/README.md)에 있습니다.

| 상황 | 전 | 후 |
| --- | --- | --- |
| Valkey 장애 중 김프 조회 | 60초 뒤 500 에러 | **0.51초**에 마지막 값 (`stale: true`) |
| MariaDB 무응답 중 추이 조회 | 60초 넘게 무응답 | **3.2초**에 503 |
| Kafka 3분 중단 | 체결 약 19,000건을 받지 못함(추정) | **0건** (메모리에 보관했다가 10초 안에 모두 전송) |
| premium 2대 실행 | 김프 조회가 모두 503 | 모두 정상 |
| collector 리더 강제 종료 | - | **약 13.8초** 뒤 다른 서버가 이어받음 |
| 수집이 멈춘 동안의 이력 | 멈춘 값이 30분간 진짜처럼 저장됨 | 저장하지 않고, 거래소 과거 데이터로 채움 |

## API

모든 요청은 gateway(8083)를 거치며 `X-API-Key` 헤더가 필요합니다.

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| GET | `/v1/coins` | 지원 코인 목록 |
| GET | `/v1/coins/{symbol}` | 코인 상세 (거래소별 마켓 코드) |
| GET | `/v1/coins/{symbol}/premium` | 현재 김프 |
| GET | `/v1/coins/{symbol}/premium/history?from=&to=&interval=` | 김프 추이 캔들 (1m·1h·1d, 1d는 KST 자정 기준) |

```bash
curl -i -H "X-API-Key: $CLIENT_KEY" localhost:8083/v1/coins/BTC/premium
```

- **요청 한도**: 키마다 1분에 60번. 남은 횟수는 `X-RateLimit-Remaining` 헤더로 알려 주고, 넘으면 `429`와 `Retry-After`(초)를 응답합니다.
- **오래된 값**: `stale: true`면 최신이 아닐 수 있는 값입니다. 화면에 지연 표시가 필요합니다.
- **에러**: ProblemDetail(RFC 9457) 형식이며 `code`로 구분합니다 (`API_KEY_INVALID`, `RATE_LIMITED`, `UNSUPPORTED_SYMBOL` 등).
- 📘 **API 문서 (Mintlify)**: https://uni-5277cc74.mintlify.site

## 실행하기

처음이라면 **[설치 가이드](docs/guides/setup.md)**를 따라 하세요. 준비물부터 첫 API Key 발급까지 순서대로 있습니다. 이미 설치했다면 이렇게 켭니다.

```bash
docker compose up -d                              # MariaDB, Kafka, Valkey, flagd, kafbat UI
./gradlew :services:collector-service:bootRun     # 터미널 1
./gradlew :services:premium-service:bootRun       # 터미널 2
./gradlew :services:gateway-service:bootRun       # 터미널 3
```

테스트는 Docker가 켜져 있고 `.env`가 있으면 됩니다. 필요한 컨테이너는 Testcontainers가 띄웁니다.

```bash
./gradlew test
```

## 기술 스택

| 영역 | 사용 중 | 도입 예정 |
| --- | --- | --- |
| 언어·프레임워크 | Java 21 (Virtual Threads), Spring Boot 4.1 | Kotlin |
| 입구 | Spring Cloud Gateway (WebMVC), Spring Security, API Key | OAuth (Keycloak) |
| 메시징 | Kafka 4.1 (KRaft) | Kafka Streams, Outbox |
| 데이터 | MariaDB 11.8, jOOQ 3.21, Flyway, Valkey 9.0 | - |
| 안정성 | Resilience4j, ShedLock, 리더 선출, 공백 보정, Feature Flag (OpenFeature + flagd) | - |
| 테스트 | JUnit 5, Testcontainers 2, Toxiproxy(장애 주입), ArchUnit | - |
| API 문서 | springdoc-openapi 3, Mintlify | CI에서 openapi.json 자동 갱신 |
| 빌드·인프라 | Gradle 8.14 (Kotlin DSL), Docker Compose | K8s(kind), ArgoCD, GitHub Actions, Terraform + AWS |
| 관측 | 구조화 로그, 요청 번호 추적, Actuator | OpenTelemetry, Grafana |

## 모듈 구조

```
coin-premium/
├── common/event-contract/      # 서비스 간 이벤트 형식, 지원 코인 목록 (순수 Java)
├── services/collector-service/ # 거래소·환율 수집 → Kafka 발행
├── services/premium-service/   # 김프 계산·조회 API·1분 저장·공백 보정
├── services/gateway-service/   # 인증·인가·요청 수 제한 → premium으로 전달
├── config/                     # flagd 플래그, MariaDB 초기화
├── docs/                       # 개발 문서: 가이드, 아키텍처, ADR, 트러블슈팅, 실험
└── api-docs/                   # API 사용자 문서 (Mintlify)
```

## 진행 현황

**1단계: MVP (v0.1.0)**
- [x] Upbit·Binance 실시간 수집, 환율 수집, Kafka 파이프라인
- [x] 김프 계산, 조회·추이 API, 1분 이력 저장
- [x] 에러 응답 표준화, API 문서

**2단계: 안정성 (v0.2.0)**
- [x] 외부 장애 방어 (재시도, 서킷 브레이커, 시세 보관함)
- [x] 여러 대 실행 (공유 저장소, 스케줄러 락, 리더 선출)
- [x] 코인 목록 관리, 빈 구간 자동 보정
- [x] 장애 주입 테스트 (Valkey, MariaDB, 네트워크)
- [x] Feature Flag (거래소별 수집, 보정 켜고 끄기)
- [x] gateway (API Key 인증, 역할별 권한, 요청 수 제한)

**다음: 3단계** 통합 캔들, 전체 코인 김프 API, 키별 권한 플래그

## 문서

- [설치 가이드](docs/guides/setup.md)
- [아키텍처 개요](docs/architecture/overview.md)
- [ADR (기술 결정 기록)](docs/adr/README.md)
- [트러블슈팅](docs/troubleshooting/README.md)
- [성능·장애 실험](docs/performance/README.md)
- [이벤트 명세](docs/events.md), [데이터 정책](docs/policy.md)
- [API 문서 (Mintlify)](https://uni-5277cc74.mintlify.site)
