# 0034. API 정문: Spring Cloud Gateway (WebMVC판)

- 상태: 채택
- 날짜: 2026-12-07
- 관련: #119, ADR 0015, ADR 0017

## 맥락
- 외부 요청이 premium(8081)으로 바로 들어온다. 이후 API Key 인증·인가, 요청 수 제한을 붙여야 하는데, premium 안에 넣으면 서비스가 늘어날 때마다 같은 코드를 반복하게 된다.
- 필요한 것은 모든 요청이 먼저 지나는 **한 곳(정문)** 이다. 이번에는 정문을 세우고 premium으로 안내하는 데까지만 한다.
- premium의 `RequestIdFilter`는 "gateway가 넘겨주는 `X-Request-Id`가 있으면 재사용"하도록 이미 만들어져 있다 (ADR 0017).

## 선택지
**1. 정문을 무엇으로 만들까**
- A: 직접 구현 (Spring MVC 컨트롤러 + RestClient로 전달)
- B: Spring Cloud Gateway **WebFlux판** (리액티브)
- C: Spring Cloud Gateway **WebMVC판** (서블릿)
- D: 외부 프록시 (Nginx 등)

**2. premium 주소를 어떻게 찾을까**
- 고정 주소 / 서비스 탐색(Eureka 등)

## 결정
C, 고정 주소.

- Spring Cloud 2025.1.4 (Spring Boot 4.1.2 지원 릴리스, gateway 5.0.4), `spring-cloud-starter-gateway-server-webmvc`.
- Spring Cloud BOM은 **gateway 모듈에만** 적용한다. 루트 `subprojects`에 넣으면 Spring Cloud를 쓰지 않는 collector·premium까지 버전표 영향을 받는다.
- 포트 8083, 가상 스레드 사용.
- 라우트 하나: `/v1/**` → `gateway.premium-url` (기본 `http://localhost:8081`), 경로는 그대로 전달.
- 서비스 탐색은 끈다 (`spring.cloud.discovery.enabled: false`). 켜 두면 health에 `discoveryComposite: UNKNOWN`이 나온다.

**요청 ID**
- gateway의 `RequestIdFilter`가 가장 먼저 실행되어 번호를 정한다 (premium과 같은 규칙: 유효한 헤더는 재사용, 없거나 형식이 틀리면 UUID).
- 서블릿 요청 헤더는 바꿀 수 없어서, `X-Request-Id`만 정해진 값으로 보이게 하는 요청 포장지(`HttpServletRequestWrapper`)를 다음 단계에 넘긴다. gateway는 이 포장지에서 헤더를 읽어 premium 요청을 만든다.
- premium도 같은 값을 응답 헤더로 돌려주므로 응답에 두 줄이 겹친다. 라우트 필터 `RemoveResponseHeader=X-Request-Id`로 premium 쪽을 지우고 gateway 쪽을 남긴다. gateway 쪽은 premium에 가지 않은 요청(이후 401·429, 502·504)에도 붙기 때문이다.

**premium 호출 실패**
| 상황 | 원인 예외 (`ResourceAccessException` 안쪽) | 응답 | code |
| --- | --- | --- | --- |
| premium 꺼짐·포트 닫힘 | `ConnectException` | 502 | `UPSTREAM_UNAVAILABLE` |
| 연결·응답 대기 초과 | `HttpTimeoutException` (연결 초과는 하위 타입 `HttpConnectTimeoutException`) | 504 | `UPSTREAM_TIMEOUT` |
| premium이 직접 만든 에러 (400, 404, 503 등) | 예외 없음 | 그대로 전달 | premium의 code |

- 대기 한도는 Spring Boot HTTP 클라이언트 설정으로 정한다: `spring.http.clients.connect-timeout: 1s`, `read-timeout: 5s` (premium DB 쿼리 한도 3s + 여유). gateway WebMVC는 Boot가 만든 `RestClient`(JDK HttpClient)로 premium을 부른다.
- 응답 모양은 premium과 같다: ProblemDetail + `code` (ADR 0015).

## 이유
**C를 고른 이유**
- A는 헤더 복사, hop-by-hop 헤더 제거, 스트리밍 전달, 경로별 필터를 직접 만들어야 한다. 라우트가 늘수록 gateway 프레임워크를 다시 만드는 셈이 된다.
- B는 Redis 요청 제한 필터가 기본으로 들어 있지만, 리액티브 방식이라 MDC·예외 처리·테스트 패턴을 기존 서비스에서 가져올 수 없다. 8번 묶음의 학습 목표(인증·인가, 요청 수 제한)보다 리액티브 학습이 더 커진다.
- C는 기존 서비스와 같은 서블릿 모델이라 `OncePerRequestFilter`, `@RestControllerAdvice`, MockMvc·SpringBootTest를 그대로 쓴다. 가상 스레드로 "기다리는 요청이 스레드를 묶는" 부담도 줄였다.
- D는 API Key 검사·요청 수 제한을 Java 코드로 다루기 어렵고, 설정 언어를 하나 더 배워야 한다.

**고정 주소를 고른 이유**
- premium 주소가 하나로 고정돼 있어, 서비스 탐색 서버를 하나 더 띄워도 얻는 것이 없다.

## 결과
| 확인 | 결과 |
| --- | --- |
| `GET :8083/v1/coins` | premium 응답 그대로 (200) |
| `/v1`이 아닌 경로 | premium으로 가지 않고 gateway가 404 |
| 요청 ID | gateway가 만든 값이 premium까지 이어짐, 응답 헤더는 한 줄 |
| premium 꺼짐 | 502 `UPSTREAM_UNAVAILABLE` (problem+json, 요청 ID 포함) |
| premium 응답 지연 | 504 `UPSTREAM_TIMEOUT` |
| premium의 503 | 바꾸지 않고 그대로 전달 |

검증: 수동 확인 (curl) + `GatewayRoutingTest`·`GatewayUpstreamDownTest` (JDK 내장 HTTP 서버로 만든 가짜 premium) + 단위 테스트 (`RequestIdFilterTest`, `GatewayExceptionHandlerTest`).

## 트레이드오프
- **premium 직접 접근(8081)이 아직 열려 있다.** 로컬 개발 편의를 위해 남겨 둔다. 외부에는 8083만 공개해야 API Key 검사를 우회할 수 없다 (배포 단계에서 막기).
- **premium 여러 대로 나눠 보내기 없음.** 고정 주소 하나라 premium을 늘려도 gateway는 한 대에만 보낸다. 7단계(K8s Service 또는 로드밸런서)에서 다시 본다.
- **`RequestIdFilter`가 premium과 gateway에 중복된다.** event-contract는 Spring 의존 금지라 공통 모듈로 뺄 곳이 없다 (ADR 0032와 같은 판단). 세 번째 서비스가 생기면 다시 본다.
- **응답 대기 한도는 모든 경로에 같다 (5초).** 추이 API처럼 오래 걸리는 경로가 생기면 라우트별 한도를 검토한다.
- Swagger UI는 아직 gateway를 거치지 않는다 (8081 직접).
