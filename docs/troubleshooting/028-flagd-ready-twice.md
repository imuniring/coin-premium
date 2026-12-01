# 028. 핸들러를 provider 등록 전에 달아도 flagd 연결 완료 로그가 두 번

- 날짜: 2026-12-01
- 관련: #113, 트러블슈팅 026, ADR 0032

## 증상
트러블슈팅 026의 해결(핸들러를 `setProvider` **전에** 등록)을 collector에도 적용했는데, 기동 시 연결 완료가 여전히 두 번 찍혔다.

```
22:39:36.015 [er.stateWatcher] FlagdProvider    : Initialized FlagdProvider
22:39:36.019 [andler-thread-1] FeatureFlagConfig: [flag] flagd 연결 완료 - 127.0.0.1:8015
22:39:36.020 [andler-thread-2] FeatureFlagConfig: [flag] flagd 연결 완료 - 127.0.0.1:8015
```

핸들러는 이미 이벤트보다 먼저 달려 있으므로, 026의 원인 2번 추정("늦게 달아서 등록 시 즉시 실행과 겹침")으로는 설명되지 않는다.

## 원인
**READY 이벤트가 실제로 두 번 발생한다.** 핸들러 등록 순서와는 관계없다. (flagd provider 0.15.0, OpenFeature SDK 1.23.0 소스 확인)

1. **provider가 직접 보내는 READY**
   - `FlagdProvider.initialize()`는 동기화 스트림이 연결될 때까지 기다린다 (`waitForInitialization`).
   - 그 사이 스트림이 연결되면 `onProviderEvent(PROVIDER_READY)` → `onReady()` → `emitProviderReady("connected to flagd")`.
   - `Initialized FlagdProvider` 로그가 이 시점이다.
2. **SDK가 보내는 READY**
   - `ProviderRepository.initializeProvider()`는 `initialize()`가 끝나면 `afterInit`을 부르고, `OpenFeatureAPI.emitReady()`가 READY 핸들러를 한 번 더 실행한다.
   - "초기화가 끝나면 READY를 보낸다"는 OpenFeature 규칙이다.

두 이벤트가 각각 핸들러 스레드에서 실행돼 1ms 차이로 두 줄이 찍힌다.

## 해결
**코드로 막지 않는다.**
- 중복은 INFO 한 줄이고, 플래그 평가에는 영향이 없다.
- 막으려면 핸들러에 "이미 READY를 봤는가" 상태를 두거나 이벤트 메시지(`connected to flagd`)로 거르는 수밖에 없다. 라이브러리 내부 동작에 기대는 코드라 얻는 것보다 잃는 것이 많다.
- 5단계에서 로그 기반 알림을 만들 때, `flagd 연결 완료`는 **횟수가 아니라 존재 여부**로만 본다.

핸들러를 `setProvider` 전에 다는 순서(026의 해결)는 그대로 둔다. 해가 없고, 이벤트를 놓치지 않는 안전한 순서다.

## 배운 점
- "추정"으로 남긴 원인은 다음에 같은 현상이 나오면 **소스로 확인**한다. 026의 추정을 그대로 믿고 collector에 같은 수정을 넣었지만 효과가 없었다.
- 이벤트 핸들러가 두 번 불리는 것을 보면, 등록 순서보다 먼저 **이벤트를 보내는 쪽이 몇 군데인지** 확인한다.
