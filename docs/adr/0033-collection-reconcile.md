# 0033. 거래소별 수집 ON/OFF: 한 곳에서 판단하는 reconcile 루프

- 상태: 채택
- 날짜: 2026-12-01
- 관련: #113, #115, ADR 0032

## 맥락
- ADR 0032로 운영 플래그 `collect-upbit`, `collect-binance`를 만들었지만, collector는 아직 플래그를 읽지 않았다.
- 지금까지 수집을 켜고 끄는 조건은 리더 선출 하나였다. `LeaderElection`의 onGranted/onRevoked 콜백이 모든 WebSocket을 직접 activate/deactivate했다.
- 이제 조건이 둘이다: **수집 여부 = 리더인가 AND 플래그 on**.
- 두 조건은 바뀌는 방식이 다르다.
  - 리더 여부: `LeaderElection`이 콜백으로 알려준다.
  - 플래그: flagd가 앱 메모리의 값만 바꾸고, 수집 코드에 알려주는 곳이 없다.

## 선택지
**1. 판단을 어디서 하나**
- A: 리더 콜백과 플래그 변경 이벤트가 각자 activate/deactivate
- B: 원하는 상태(리더 ∧ 플래그)와 지금 상태(WebSocket active)를 비교해 맞추는 reconcile 한 곳

**2. 언제 맞추나**
- A: 주기적으로만
- B: 리더 변경은 즉시, 플래그는 주기적으로 (둘 다 같은 reconcile 호출)

**3. 플래그를 어떻게 읽나**
- A: reconcile이 OpenFeature `Client`를 직접 호출
- B: `application.port.out.CollectionSwitch` 포트로 감싸고 flagd 어댑터가 구현

## 결정
1-B, 2-B, 3-B.

```
LeaderElection ──onGranted──▶ reconciler.leaderGranted()  ─┐
               ──onRevoked──▶ reconciler.leaderRevoked()  ─┤
                                                           ├─▶ reconcile()
@Scheduled(collector.collection.reconcile-interval) ───────┘   리더 ∧ isEnabled(거래소) → activate / deactivate
```

- `CollectionReconciler`(adapter.in.collection)가 거래소마다 원하는 상태를 계산하고, 지금 상태와 다를 때만 `activate()`/`deactivate()`를 부른다. 바뀔 때 이유(`플래그 off` / `리더 아님`)를 로그로 남긴다.
- 주기는 `PT5S`. 리더 연장 주기와 같다.
- reconciler는 `LeaderElection`을 참조하지 않는다. 콜백으로 받은 리더 여부를 `volatile` 필드에 기억한다.
- `FlagdCollectionSwitch`(adapter.out.flag)
  - 거래소 → 플래그 키는 `switch`로 매핑한다. 거래소가 추가되면 컴파일 에러로 알려준다.
  - 평가에 실패하면(연결 전, 플래그 없음 등) **기본값 on**. 실패 여부는 reason 문자열이 아니라 `errorCode`로 판단한다.
  - 실패 로그는 상태가 바뀔 때만 남기고, 기동 직후의 `PROVIDER_NOT_READY`는 INFO로 남긴다.

## 이유
**판단을 한 곳에서 하는 이유**
- 각자 켜고 끄면 "리더를 막 얻었는데 플래그는 off"처럼 두 조건이 엇갈릴 때 마지막에 부른 쪽이 이긴다. 순서에 따라 결과가 달라진다.
- reconcile은 매번 두 조건을 다시 보고 결과만 맞춘다. 이벤트를 놓치거나 순서가 꼬여도 다음 실행에서 바로잡힌다.

**리더 변경만 즉시 반영하는 이유**
- 리더를 잃었는데 다음 주기까지 수집하면, 새 리더와 함께 **리더 두 명**이 같은 체결을 Kafka에 보낸다. `LeaderElection`이 "연장 실패 시 즉시 멈춘다"고 지켜 온 규칙을 유지해야 한다.
- 플래그는 운영자가 손으로 바꾸는 킬 스위치다. 최대 5초 늦게 반영돼도 충분하다.

**포트로 감싸는 이유**
- ArchUnit 규칙(adapter.in → adapter.out 금지, application → adapter 금지)을 지킨다.
- 플래그 키·기본값·실패 해석이 어댑터 한 곳에 모인다.
- reconcile 테스트가 flagd와 `OpenFeatureAPI` 싱글톤 없이 람다 하나(`flags::get`)로 끝난다. ADR 0032가 남긴 "테스트 컨텍스트 여러 개일 때 싱글톤 shutdown() 영향" 문제를 수집 판단 테스트에서는 피한다.

**실패 시 기본값을 on으로 두는 이유**
- 플래그 시스템 장애가 시세 수집 중단으로 이어지면 안 된다 (ADR 0032 "코드 기본값은 평소 상태").
- IN_PROCESS라 flagd 연결이 끊겨도 마지막 값으로 평가된다. 기본값이 쓰이는 것은 아직 값을 한 번도 못 받았거나 플래그가 없을 때뿐이다.

## 결과
| 확인 | 결과 |
| --- | --- |
| 리더 획득 | 같은 스레드(leader-election)에서 즉시 두 거래소 수집 시작 |
| `collect-upbit` off | 3.3초 뒤 `[collect] UPBIT 수집 중단 - 플래그 off`, WebSocket 정상 종료(code=1000), 재연결 없음 |
| 그동안 바이낸스 | 영향 없음 |
| `collect-upbit` on | 3.3초 뒤 수집 시작, 재연결 성공 (실패 0회) |
| 단위 테스트 | `CollectionReconcilerTest` 7개, `FlagdCollectionSwitchTest` 5개 |

검증: 단위 테스트 + 수동 확인 (flags.flagd.json 수정, 앱 로그).

## 트레이드오프
- 플래그를 끈 뒤 실제로 멈추기까지 최대 reconcile 주기(5초)만큼 늦다.
- reconcile이 5초마다 플래그를 평가한다. IN_PROCESS라 메모리 조회뿐이어서 비용은 무시할 수준이다.
- `ExchangeWebSocketClient`에 `exchange()`가 생겨 기존 `name()`과 겹친다. 리팩토링 목록의 "ExchangeWebSocketClient 쪼개기" 때 정리한다.
- `state: DISABLED`는 기본값(on)으로 평가된다 (#117 실측: `value=true, reason=DISABLED`, errorCode 없음). 에러가 아니므로 어댑터의 평가 실패 로그도 남지 않는다. 운영자가 DISABLED로 끄려 하면 조용히 켜지므로 ADR 0032 운영 주의를 따른다.

## 추가: premium 백필 일시정지 (#115)
같은 패턴을 premium 백필(`backfill-enabled`)에 적용했다. 다만 reconcile 루프는 두지 않았다.

| | collector 수집 | premium 백필 |
| --- | --- | --- |
| 끄는 대상 | 계속 열려 있는 WebSocket 연결 | 10분마다 한 번 도는 작업 |
| 확인 시점 | reconcile 루프 (5초) | 회차 시작 시 (`BackfillScheduler.run()`) |
| 끄면 | 연결을 닫아야 함 | 그 회차를 건너뛰면 끝 |

- `BackfillSwitch` 포트 + `FlagdBackfillSwitch` 어댑터. 평가 실패는 기본값 on.
- 10분에 한 번 불리므로 실패 로그는 상태 변화가 아니라 실패할 때마다 남긴다.
- 확인 위치는 ShedLock·MDC 안쪽이다. 건너뛴 회차도 한 대에서 `jobId`와 함께 `[backfill] 플래그 off - 이번 회차 건너뜀`으로 남는다.
- 실행 중인 백필은 끊지 않는다 (회차 단위 판단).
- 백필은 최근 6시간(`premium.backfill.lookback`)만 검사한다. 6시간 넘게 꺼 두면 다시 켜도 그보다 오래된 공백은 채우지 않는다 (4단계 일일 배치 대상).
