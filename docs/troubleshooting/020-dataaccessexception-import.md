# 020. jOOQ·Spring DataAccessException import 혼동

- 날짜: 2026-11-27 (#93), 2026-11-30 재현 (#103)
- 관련: #93, #103, ADR 0029, ADR 0031

## 증상
DB 장애를 `HistoryUnavailableException`으로 바꾸는 catch를 넣었는데, 추이 API가 계속 **500**을 응답했다.

```java
} catch (DataAccessException e) {   // 잡히지 않음
    throw new HistoryUnavailableException(...);
}
```

로그에 찍힌 실제 예외는 이것이었다.

```
Request processing failed: org.springframework.dao.DataAccessResourceFailureException: jOOQ; SQL [...]
```

## 원인
- 이름이 같은 `DataAccessException`이 두 개 있다.
    - `org.jooq.exception.DataAccessException` (jOOQ)
    - `org.springframework.dao.DataAccessException` (Spring)
- Spring Boot의 jOOQ 자동 설정은 jOOQ 예외를 **Spring 예외로 번역**해서 던진다. 로그의 `DataAccessResourceFailureException`이 그 결과다.
- IntelliJ 자동 import에서 jOOQ 쪽을 골라, catch가 Spring 예외를 지나쳤다.

## 해결
Spring 쪽을 import한다.

```java
import org.springframework.dao.DataAccessException;   // Spring Boot가 jOOQ 예외를 이걸로 번역해서 던짐
```

Valkey 어댑터(Spring Data Redis)도 같은 Spring 예외를 던지므로, 저장소 예외는 모두 이쪽으로 잡는다.

## 배운 점
- catch가 동작하지 않으면 로그의 **실제 예외 패키지**부터 본다.
- 같은 실수가 두 번 나왔다. 반복되면 ArchUnit 규칙으로 막을 수 있다.

```java
@ArchTest
static final ArchRule no_jooq_data_access_exception = noClasses()
        .should().dependOnClassesThat()
        .haveFullyQualifiedName("org.jooq.exception.DataAccessException")
        .because("Spring Boot가 jOOQ 예외를 org.springframework.dao.DataAccessException으로 번역해서 던진다");
```