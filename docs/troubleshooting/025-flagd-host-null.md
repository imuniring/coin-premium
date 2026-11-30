# 025. flagd 주소가 null로 들어가 연결 실패가 반복됨

- 날짜: 2026-11-30
- 관련: #109, ADR 0032

## 증상
collector는 정상 기동했지만, flagd 연결 실패 로그가 몇 초마다 반복됐다. flagd는 떠 있었다.

```
WARN  [Channel<1>: (null:8015)] Failed to resolve name ... Unable to resolve host null
ERROR [flag] flagd 연결 실패 - there has been an error
```

## 원인
- `application.yml`의 `feature-flag` 설정이 바인딩되지 않아 `host`가 `null`이었다. (`feature-flag`는 최상위 키여야 한다. 다른 블록 안으로 들여쓰면 `collector.feature-flag.host`처럼 다른 키가 된다.)
- `FlagdOptions.builder().host(null)`처럼 null을 **명시적으로** 넘겨 provider의 기본값(`localhost`)까지 덮어썼다. 포트는 0으로 들어가 IN_PROCESS 기본값 8015가 쓰인 것으로 보인다.
- flagd 장애에도 앱이 뜨도록 연결을 기다리지 않게 만들었기 때문에(ADR 0032), **설정 실수도 외부 장애처럼 조용히 넘어갔다.**

## 해결
- `feature-flag` 블록을 최상위로 둔다.
- 설정값을 기동 시점에 검증한다. 누락이면 앱이 바로 실패한다.

```java
@ConfigurationProperties(prefix = "feature-flag")
public record FeatureFlagProperties(String host, int port) {

    public FeatureFlagProperties {
        Objects.requireNonNull(host, "feature-flag.host 설정이 없음");
        if (host.isBlank()) {
            throw new IllegalArgumentException("feature-flag.host가 비어 있음");
        }
        if (port <= 0) {
            throw new IllegalArgumentException("feature-flag.port는 양수여야 함: " + port);
        }
    }
}
```

## 배운 점
- **외부 장애**(flagd가 죽음)와 **설정 오류**(주소 누락)는 다르게 다룬다.
    - 외부 장애: 운영 중 생기는 일 → 앱은 버틴다.
    - 설정 오류: 배포 실수 → 조용히 돌면 위험하므로 뜨자마자 실패한다.
- 로그에 `null`이 보이면 외부 연결보다 내 설정 바인딩을 먼저 본다.
