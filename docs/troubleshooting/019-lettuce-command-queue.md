# 019. Lettuce가 끊김 중 명령을 쌓아 두고, 복구 후에도 재연결을 기다림

- 날짜: 2026-11-27
- 관련: #93, #97, ADR 0029

## 증상
- Toxiproxy로 Valkey 연결을 끊거나 응답을 막으면, 김프 조회 API가 **60초 동안 멈췄다가 500**을 응답했다.
- 장애를 풀어도(`proxy.enable()`) 바로 정상이 되지 않고, 몇 초 동안 Valkey 명령이 계속 실패했다.

## 원인
**① 명령을 대기열에 쌓음**
- Lettuce는 자동 재연결이 켜져 있으면, 연결이 끊긴 동안 들어온 명령을 **바로 실패시키지 않고 대기열에 쌓아 둔다.** 재연결되면 보내려는 것이다.
- `spring.data.redis.timeout`을 설정하지 않으면 명령 응답 대기가 Lettuce 기본값 **60초**라, 명령이 60초 동안 대기열에서 기다리다 실패했다.

**② 재연결은 백그라운드에서 따로 진행**
- 연결이 끊기면 Lettuce의 `ConnectionWatchdog`이 간격을 두고 재연결을 시도한다.
- 그래서 Valkey가 살아나도 다음 재연결 시도 전까지는 명령이 실패한다. 로그로 확인할 수 있다.

```
i.l.core.protocol.ConnectionWatchdog : Reconnecting, last destination was localhost/...
i.l.core.protocol.ReconnectionHandler : Reconnected to localhost/...
```

## 해결
- 명령 대기 시간을 줄였다. 같은 서버 안 저장소라 평소 1ms 남짓이다.

```yaml
spring:
  data:
    redis:
      timeout: 500ms         # 명령 응답 대기 (기본 60초)
      connect-timeout: 1s    # 연결 맺기 대기
```

- 앱은 장애 중 마지막 값을 `stale`로 응답한다 (ADR 0029).
- 테스트는 장애를 푼 뒤 Valkey 명령이 성공할 때까지 기다린다.

```java
await().atMost(Duration.ofSeconds(40))
        .ignoreException(MarketDataUnavailableException.class)
        .untilAsserted(...);
```

## 배운 점
- 자동 재연결 클라이언트는 "끊김 = 즉시 실패"가 아니다. 대기열에 쌓이는 동안의 대기 시간이 곧 장애 시 응답 시간이 된다.
- 장애 복구 시점과 클라이언트 재연결 시점은 다르다. 복구 후 동작을 검증할 때는 재연결 대기까지 고려한다.
- 끊김 중 명령을 즉시 거부하는 옵션(`disconnectedBehavior = REJECT_COMMANDS`)도 있지만, 응답 없음(`pause`) 장애는 여전히 timeout에 걸리므로 timeout 설정이 먼저다.