# 031. 잘못된 JSON에 400은 나오는데 code가 없음 (기본 예외 처리기가 먼저 잡음)

- 날짜: 2026-12-13
- 관련: #123, ADR 0036

## 증상
키 발급 API에 잘못된 요청을 보내는 테스트 중 두 개만 실패했다. 400은 맞는데 우리 형식(`code`)이 아니었다.

```
"role": "SUPER"        → 400 {"detail":"Failed to read request","status":400,"title":"Bad Request"}
본문이 JSON이 아님      → 400 (같은 응답)
name이 비어 있음        → 400 {"code":"INVALID_REQUEST", ...}   ← 이건 정상
```

`GatewayExceptionHandler`에는 `HttpMessageNotReadableException` 처리 메서드를 분명히 넣어 두었다.

## 원인
**같은 예외를 처리하는 곳이 두 군데였고, Spring Boot 기본 처리기가 먼저였다.**

1. `spring.mvc.problemdetails.enabled: true`이면 Spring Boot가 `ProblemDetailsExceptionHandler`(`ResponseEntityExceptionHandler` 상속)를 등록한다. 이 처리기는 `HttpMessageNotReadableException` 같은 Spring MVC 표준 예외를 처리한다.
2. 처리기(`@ControllerAdvice`)가 여럿이면 순서대로 물어보고, 처음 맞는 곳이 처리한다. 우리 처리기에는 순서가 없어 기본값(가장 뒤)이었고, Boot 쪽이 앞섰다.
3. `name`이 비어 있는 경우는 우리가 만든 `InvalidApiKeyRequestException`이라 Boot 처리기가 모르는 예외다. 그래서 그쪽만 정상이었다.

## 해결
우리 처리기를 맨 앞에 둔다.

```java
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class GatewayExceptionHandler {
```

우리 처리기가 처리하지 않는 예외는 그대로 다음 처리기(Boot 기본)로 넘어가므로, 다른 오류 응답은 바뀌지 않는다.

## 배운 점
- Spring 표준 예외(`HttpMessageNotReadableException`, `MethodArgumentTypeMismatchException` 등)를 직접 처리하려면 처리기 순서를 정해야 한다. 직접 만든 예외는 상관없다.
- 상태 코드만 보는 테스트였다면 지나쳤다. 응답 본문의 `code`까지 확인해서 잡았다.
