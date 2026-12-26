# 아키텍처 개요

한 단계씩 눌러 보려면 [구조와 흐름 페이지](https://imuniring.github.io/coin-premium/architecture/flow.html)(원본: [flow.html](flow.html))를 연다.

2단계(v0.2.0) 기준이다. 결정의 배경은 [ADR](../adr/README.md), 이벤트 형식은 [이벤트 명세](../events.md), 화면에 보이는 규칙은 [데이터 정책](../policy.md)에 있다.

## 전체 그림

```mermaid
flowchart LR
    USER[클라이언트] -->|"X-API-Key"| GW

    subgraph EXT[외부 API]
        direction TB
        UP[Upbit]
        BN[Binance]
        EX[수출입은행]
    end

    UP & BN -->|체결 WebSocket| COL
    EX -->|"환율 REST (30분마다)"| COL

    subgraph SVC[서비스]
        direction TB
        COL["collector :8082<br/>여러 대 중 리더 1대만 수집"]
        PRE["premium :8081<br/>김프 계산·조회·저장"]
        GW["gateway :8083<br/>인증·인가·요청 수 제한"]
    end

    COL -->|시세·환율 이벤트| K[(Kafka)]
    K --> PRE
    GW -->|"/v1/**"| PRE

    PRE <-->|최신 시세·환율, 스케줄러 락| V[(Valkey)]
    COL <-->|리더 열쇠| V
    GW <-->|요청 수| V
    PRE <-->|1분 김프 이력, 환율 이력| DB[(MariaDB<br/>coin_premium)]
    GW <-->|API Key| DBG[(MariaDB<br/>coin_gateway)]
    F[flagd] -.->|기능 켜기·끄기| COL & PRE
```

| 서비스 | 맡은 일 | 외부에 여는 것 |
| --- | --- | --- |
| gateway | 바깥 요청의 유일한 입구. API Key 인증·인가, 요청 수 제한, premium으로 전달 | `/v1/**`, `/admin/**`(ADMIN), `/actuator/health` |
| premium | 시세·환율을 받아 김프 계산, 조회 API, 1분마다 저장, 빈 구간 보정 | 내부용 (gateway가 호출) |
| collector | 거래소 체결과 환율을 받아 Kafka로 발행 | Actuator만 |
| event-contract | 서비스 사이 이벤트 형식과 지원 코인 목록 (공통 모듈, 순수 Java) | - |

- 수집(collector)과 계산(premium)은 서로 직접 부르지 않고 Kafka로만 이어진다. premium이 잠시 멈춰도 수집은 계속된다.
- 서비스끼리 직접 부르는 곳은 gateway → premium 하나뿐이다.

## 저장소가 맡은 일

| 저장소 | 담는 것 | 잃어버리면 |
| --- | --- | --- |
| Kafka | 시세(`market.ticker.v1`, 파티션 3), 환율(`market.exchange-rate.v1`, 파티션 1) | collector가 최대 50,000건을 메모리에 보관했다가 다시 보냄 (ADR 0020) |
| Valkey | `quote:{거래소}:{심볼}`, `fx:USD-KRW` 최신값 / `leader:collector` 리더 열쇠 / 스케줄러 락 / `gateway:rate-limit:{id}` 요청 수 | 시세는 다음 체결로, 환율은 DB 이력에서 1분 안에 복구 (ADR 0030) |
| MariaDB `coin_premium` | 1분 김프 이력, 환율 이력 | 실시간 조회는 계속됨, 추이 API만 503 (ADR 0031) |
| MariaDB `coin_gateway` | API Key의 지문(SHA-256). 원문은 저장하지 않음 | 최근 30초 안에 확인한 키만 통과, 나머지는 503 (ADR 0038) |

같은 MariaDB 서버지만 데이터베이스와 사용자를 나눠, 서비스끼리 서로의 테이블을 볼 수 없다.

## 흐름 1. 시세가 김프가 되기까지

```mermaid
sequenceDiagram
    participant EX as Upbit / Binance
    participant COL as collector (리더)
    participant K as Kafka
    participant PRE as premium
    participant V as Valkey
    participant DB as MariaDB

    EX->>COL: 체결 메시지
    COL->>COL: 보관함에 넣기
    COL->>K: 전담 스레드가 발행 (key = 심볼)
    K->>PRE: 구독
    PRE->>V: 최신 시세 덮어쓰기
    loop 매 분 0초 (여러 대 중 1대만)
        PRE->>V: 시세·환율 읽기
        PRE->>PRE: 김프 계산
        PRE->>DB: 저장 (60초 넘게 오래된 시세면 건너뜀)
    end
    loop 10분마다 (여러 대 중 1대만)
        PRE->>DB: 최근 6시간에서 빈 분 찾기
        PRE->>EX: 과거 1분 캔들 조회
        PRE->>DB: 빈 분만 채우기 (BACKFILL)
    end
```

환율도 같은 길로 흐르며, Valkey(최신값)와 DB(이력) 두 곳에 저장한다. 이력은 빈 구간을 "그 시각의 환율"로 계산할 때 쓴다 (ADR 0028).

## 흐름 2. API 요청 하나가 지나가는 길

```mermaid
flowchart TB
    REQ[요청] --> RID["RequestIdFilter<br/>요청 번호 붙이기"]
    RID --> AUTHN["ApiKeyAuthenticationFilter<br/>누구인가"]
    AUTHN -->|틀린 키| E401[401]
    AUTHN -->|DB 장애로 확인 불가| E503[503]
    AUTHN --> AUTHZ["AuthorizationFilter<br/>여기 들어와도 되나"]
    AUTHZ -->|키 없음| E401
    AUTHZ -->|CLIENT가 /admin 요청| E403[403]
    AUTHZ --> RL["RateLimitFilter<br/>1분 60번 안인가"]
    RL -->|초과| E429[429]
    RL --> ROUTE["라우팅<br/>X-API-Key를 떼고 전달"]
    ROUTE -->|연결 실패 / 응답 없음| E502[502 / 504]
    ROUTE --> PRE[premium]
```

- 앞 단계에서 막힌 요청은 뒤로 가지 않는다. 그래서 401·403은 요청 수에 세지 않는다.
- 요청 번호(`X-Request-Id`)는 premium까지 이어져, 두 서비스의 로그를 같은 번호로 찾을 수 있다.
- 에러는 모두 ProblemDetail + `code` 형식이다 (ADR 0015).

## 여러 대로 늘리면

| 서비스 | 늘리면 | 한계 |
| --- | --- | --- |
| collector | 리더가 죽었을 때 다른 한 대가 15~20초 안에 넘겨받는다 | 수집은 항상 한 대라 처리량은 늘지 않는다 |
| premium | 조회와 시세 수신을 나눠 맡는다. 최신값이 Valkey에 있어 어느 쪽에 물어도 같은 답 | 시세 수신은 파티션 수인 3대까지, 환율은 1대만 받는다 |
| gateway | 요청을 나눠 맡는다. 요청 수를 Valkey에 세므로 한도도 함께 쓴다 | premium 주소가 하나로 고정돼 있어 여러 대로 나눠 보내지 못한다 (7단계) |
| Kafka·Valkey·MariaDB·flagd | - | 지금은 한 대씩이다 (이중화는 7단계) |

## 장애가 나면

| 장애 | 사용자에게 보이는 것 | 근거 |
| --- | --- | --- |
| Valkey | 김프는 마지막 값 + `stale: true`. 요청 수 제한은 건너뜀 | ADR 0029, 0037 |
| MariaDB | 현재 김프는 정상, 추이는 503. 처음 보는 API Key도 503 | ADR 0031, 0038 |
| Kafka | 새 시세가 안 들어와 60초 뒤 `stale: true`. 복구되면 밀린 시세를 다시 보냄 | ADR 0020, 0026 |
| flagd | 영향 없음 (마지막으로 받은 값, 없으면 "켜짐"으로 동작) | ADR 0032 |
| 거래소 연결 끊김 | 1초 → 2초 → 4초 … 최대 60초 간격으로 재연결. 빈 구간은 나중에 보정 | ADR 0009, 0027 |
| premium | gateway가 502(연결 실패) 또는 504(응답 없음) | ADR 0034 |

## collector 안쪽

```mermaid
flowchart LR
    LE["LeaderElection<br/>열쇠를 5초마다 연장"] -->|리더 됨·잃음| RC
    FS["FlagdCollectionSwitch<br/>거래소별 플래그"] -->|5초마다 확인| RC
    RC["CollectionReconciler<br/>리더이고 플래그가 켜졌으면 수집"] -->|켜기·끄기| WS
    WS["Upbit·Binance<br/>WebSocketClient"] --> BUF["BufferedTickerPublisher<br/>보관함"]
    BUF --> KP["KafkaTickerPublisher"]
    LE -->|리더일 때만| FX["ExchangeRateScheduler"]
    FX --> KE["KoreaEximClient<br/>재시도·서킷 브레이커"]
```

```
collector/
├── application/
│   ├── port/out/       TickerPublisher, ExchangeRateFetcher, ExchangeRatePublisher, CollectionSwitch
│   └── service/        ExchangeRateCollector
├── adapter/
│   ├── in/leader/      LeaderElection
│   ├── in/collection/  CollectionReconciler
│   ├── in/websocket/   ExchangeWebSocketClient (공통) ← upbit, binance
│   │                   ReconnectBackoff, MessageAssembler
│   ├── in/scheduler/   ExchangeRateScheduler
│   ├── out/kafka/      BufferedTickerPublisher → KafkaTickerPublisher, KafkaExchangeRatePublisher
│   ├── out/koreaexim/  KoreaEximClient
│   └── out/flag/       FlagdCollectionSwitch
└── config/
```

## premium 안쪽

```
premium/
├── domain/              KimchiPremium, PriceQuote, FxRate, FxSwitchRule, GapFinder, PremiumCandle ... (순수 Java)
├── application/
│   ├── port/out/        MarketDataRepository, PremiumSnapshotRepository, SnapshotTimeline,
│   │                    PremiumHistoryRepository, FxRateHistory, HistoricalPrices,
│   │                    SupportedCoins, CoinCatalog, BackfillSwitch
│   ├── service/         PremiumQueryService, PremiumSnapshotService, PremiumHistoryService,
│   │                    GapDetectionService, BackfillService, FxRateResyncService, CoinQueryService
│   └── exception/       비즈니스 예외
├── adapter/
│   ├── in/kafka/        MarketDataKafkaListener
│   ├── in/web/          coin(CoinController), premium(PremiumController),
│   │                    common(ApiExceptionHandler, ErrorCode, SymbolPath, RequestIdFilter, HTTP 입력 예외)
│   ├── in/scheduler/    PremiumSnapshot, Backfill, LastKnownRefresh, FxRateResync
│   ├── out/cache/       ValkeyMarketDataRepository
│   ├── out/persistence/ JooqPremiumSnapshotRepository, JooqPremiumHistoryRepository, JooqFxRateHistory
│   ├── out/exchange/    UpbitCandleClient, BinanceKlineClient (빈 구간 보정용 과거 캔들)
│   ├── out/registry/    CoinRegistryAdapter
│   └── out/flag/        FlagdBackfillSwitch
└── config/
```

| 스케줄러 | 주기 | 여러 대일 때 |
| --- | --- | --- |
| PremiumSnapshot | 매 분 0초 | 1대만 (ShedLock) |
| Backfill | 10분마다 | 1대만 (ShedLock) |
| LastKnownRefresh | 30초마다 | 모두 (각자 메모리에 기억) |
| FxRateResync | 1분마다 | 모두 |

조회 API와 1분 저장이 같은 `PremiumQueryService`를 쓰므로 두 값의 계산 규칙이 항상 같다.

### 예외 배치 기준
"HTTP 없이도 생길 수 있는가?"로 나눈다.

| 위치 | 예외 | 예 |
| --- | --- | --- |
| application/exception | 비즈니스 규칙 위반 (스케줄러 등 다른 입구에서도 발생) | 미지원 코인, 데이터 준비 전, 기간 초과, 저장소 장애 |
| adapter/in/web/common | HTTP 문자열 입력 형식 오류 | 심볼 형식, interval 문자열 |

HTTP 상태 코드와 ProblemDetail 변환은 모두 `ApiExceptionHandler`가 담당하며, application 예외는 HTTP를 모른다.

## gateway 안쪽

계산 규칙이 없는 서비스라 헥사고날 대신 기능별 패키지로 나눴다.

```
gateway/
├── web/        RequestIdFilter, GatewayExceptionHandler, ErrorCode
├── security/   ApiKeyAuthenticationFilter, ApiKeyAuthenticationProvider, 401·403 처리
├── ratelimit/  RateLimitFilter, RateLimiter (Lua로 세기와 만료를 한 번에), SkipLogThrottle
├── apikey/     ApiKeyService, ApiKeyLookup (30초 캐시), ApiKeyRepository, AdminKeyBootstrap
├── admin/      ApiKeyAdminController (발급·목록·폐기·교체)
└── config/     SecurityConfig (필터를 순서대로 조립)
```

## 의존 규칙 (ArchUnit으로 강제)

| 규칙 | 대상 |
| --- | --- |
| domain은 Spring·jOOQ·Kafka·Jackson·contract에 의존하지 않는다 | premium |
| application은 adapter에 의존하지 않는다 (포트만 사용) | collector, premium |
| adapter.in은 adapter.out을 직접 사용하지 않는다 | collector, premium |
| `web` 하위 패키지가 순환하지 않는다 | premium |
| jOOQ의 `DataAccessException`을 catch하지 않는다 (트러블슈팅 020) | premium |
| 하위 패키지가 순환하지 않는다 | gateway |

- 서비스끼리의 import 금지는 Gradle 모듈 의존성으로 컴파일 단계에서 강제된다.
- `event-contract`는 Spring 의존 없이 순수 Java로 유지한다.

## 로컬 인프라

| 구성 | 이미지 | 호스트 포트 | 비고 |
| --- | --- | --- | --- |
| MariaDB | mariadb:11.8 | 3307 | utf8mb4, UTC. `coin_premium`, `coin_gateway` |
| Kafka | apache/kafka:4.1.0 | 19092 | KRaft 단일 노드. 컨테이너끼리는 29092 |
| Valkey | valkey/valkey:9.0 | 6380 | 재시작해도 데이터 유지 (AOF) |
| flagd | flagd:v0.19.0 | 8013, 8015 | 8013은 curl 확인용, 8015는 앱이 받는 용도 |
| kafbat UI | kafka-ui:v1.3.0 | 8089 | Kafka 메시지 확인 화면 |

포트는 127.0.0.1에만 열어 같은 네트워크의 다른 PC에서 접근할 수 없다. 실행 방법은 [설치 가이드](../guides/setup.md)를 본다.
