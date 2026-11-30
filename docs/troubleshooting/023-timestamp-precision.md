# 023. DB(마이크로초)와 Valkey(밀리초) 시각 정밀도 차이

- 날짜: 2026-11-29
- 관련: #99, ADR 0030

## 증상
환율 자가 복구 테스트를 작성하다 코드 검토로 발견했다. 테스트 데이터를 `Instant.now()`로 만들면, 복구한 직후에도 다음 주기에 다시 "오래됨"으로 판정되어 매번 복구 WARN이 찍힐 수 있었다.

## 원인
- DB `fx_rate_history.published_at`은 `DATETIME(6)` → **마이크로초**까지 저장
- Valkey는 `toEpochMilli()`로 저장 → **밀리초**까지만 저장
- `Instant.now()`는 환경에 따라 마이크로초까지 나온다.
- DB 값을 Valkey에 복구하면 밀리초 아래가 잘려서, Valkey 값이 DB 값보다 1ms 미만만큼 "이전"이 된다.

```java
// Valkey 14:24:00.123  vs  DB 14:24:00.123456
current.publishedAt().isBefore(source.publishedAt())   // true → 또 복구
```

## 해결
- 운영 고시 시각은 "고시 일자 0시"라 소수 초가 없어 영향이 없다. 서비스 코드는 그대로 둔다.
- 테스트 시각을 밀리초로 맞춘다.

```java
/** Valkey는 밀리초까지만 저장하므로 DB(마이크로초)와 비교가 어긋나지 않게 맞춘다 */
private static Instant nowMillis() {
    return Instant.now().truncatedTo(ChronoUnit.MILLIS);
}
```

## 배운 점
- 같은 값을 두 저장소에 두고 비교할 때는 **양쪽의 정밀도**를 확인한다.
- 소수 초가 있는 시각을 쓰는 원천이 생기면(예: 체결 시각 기반 환율) 비교 전에 정밀도를 맞추는 처리가 필요하다.