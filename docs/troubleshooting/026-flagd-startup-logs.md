# 026. 기동할 때마다 flagd 연결 ERROR, 연결 완료 로그가 두 번

- 날짜: 2026-11-30
- 관련: #109, ADR 0032

## 증상
**1. 기동할 때마다 ERROR**

flagd가 정상인데도 앱을 띄울 때마다 연결 실패가 찍히고, 잠시 뒤 연결됐다.

```
16:48:25.970 ERROR [flag] flagd 연결 실패 - Initialization timeout exceeded; did not complete within the 1000 ms deadline.
16:48:31.038 INFO  [flag] flagd 연결 완료 - localhost:8015      ← 약 5초 뒤
```

**2. 연결 완료가 두 번**

premium 기동 시 같은 밀리초, 다른 스레드에서 두 번 찍혔다.

```
17:34:22.908 [andler-thread-1] [flag] flagd 연결 완료 - 127.0.0.1:8015
17:34:22.908 [andler-thread-2] [flag] flagd 연결 완료 - 127.0.0.1:8015
```

## 원인
**1. 첫 연결이 초기화 제한(1초)을 넘김**
- `localhost`는 IPv6(`::1`)부터 시도한다. flagd 포트는 `127.0.0.1`에만 열려 있어, IPv4로 넘어가기까지 지연이 생겼다.
- `127.0.0.1`로 바꾸자 ERROR → 연결 완료 간격이 약 5초에서 0.04초로 줄었다. 남은 지연은 앱 기동 중이라 첫 gRPC 연결이 1초를 살짝 넘긴 것이다.

**2. 핸들러가 두 번 실행됨 (추정)**

> **정정 (2026-12-01)**: 아래 추정은 틀렸다. 핸들러를 먼저 달아도 두 번 찍힌다. provider와 SDK가 각각 READY를 보내기 때문이다 → [트러블슈팅 028](028-flagd-ready-twice.md)

- OpenFeature는 핸들러를 등록할 때 provider가 이미 READY면 핸들러를 즉시 한 번 실행한다.
- provider를 먼저 등록하고 핸들러를 뒤에 달아서, 그 사이 연결이 끝나면 "실제 READY 이벤트"와 "등록 시 즉시 실행"이 겹쳤다.

## 해결
```java
FlagdProvider provider = new FlagdProvider(FlagdOptions.builder()
        .resolverType(Config.Resolver.IN_PROCESS)
        .host(props.host())          // yml: 127.0.0.1
        .port(props.port())
        .deadline(2000)              // 초기 연결 대기 1초 → 2초
        .build());

OpenFeatureAPI api = OpenFeatureAPI.getInstance();
api.onProviderReady(...)             // 핸들러를 provider 등록 "전에" 단다
        .onProviderConfigurationChanged(...)
        .onProviderStale(...)
        .onProviderError(...);
api.setProvider(provider);
```

- provider README의 `deadline` 기본값은 500ms인데 로그의 초기화 제한은 1000ms였다. 둘의 정확한 관계는 확인하지 않았고, 2000으로 늘린 뒤 기동 ERROR가 사라진 것을 확인했다.

## 배운 점
- 기동마다 찍히는 ERROR는 5단계에서 로그·이벤트로 알림을 걸면 **가짜 장애 알림**이 된다. 정상 상황에서는 ERROR가 나오지 않게 정리한다.
- 이벤트 핸들러는 이벤트가 생기기 **전에** 단다. 늦게 달면 "이미 일어난 일"을 알려 주는 규칙 때문에 중복이 생길 수 있다.
- 로컬 연결 주소는 바인딩한 주소(`127.0.0.1`)와 똑같이 쓴다.
