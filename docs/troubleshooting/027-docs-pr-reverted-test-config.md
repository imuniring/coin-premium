# 027. 문서 PR에 옛 테스트 설정이 섞여 들어가 장애 테스트가 깨짐

- 날짜: 2026-11-30
- 관련: #110, #107, #108, 트러블슈팅 021

## 증상
Feature Flag 작업 중 전체 테스트를 돌리자 `MariaDbOutageTest` 2개가 실패했다. DB 연결을 끊었는데 추이 API가 0.17초 만에 성공했다.

```
historyFailsFastWhenDbDown   expected: 503  but was: 200
historyFailsFastWhenDbHangs  expected: 503  but was: 200
```

같은 클래스의 스냅샷 테스트들도 0.2초 만에 통과했다. 장애가 주입되지 않았다는 신호였다.

## 원인
- 트러블슈팅 021과 같은 문제다. MariaDB 컨테이너 빈에 `@ServiceConnection`이 붙어 있어, 앱이 Toxiproxy를 거치지 않고 MariaDB에 직접 연결됐다.
- #108에서 제거한 그 한 줄이 바로 다음 문서 PR #107에 **다시 들어왔다.**

```
1f3b855 docs: 2단계 6번 묶음(장애 주입) 문서 정리 (#107)          ← TestcontainersConfig 1줄 추가
d2ee813 test(premium): 테스트 MariaDB를 Toxiproxy 뒤에 연결 (#108)  ← 같은 1줄 삭제
```

- #107의 문서 외 변경은 이 파일 1줄뿐이었다. 문서 브랜치가 #108 머지 전 상태에서 만들어져, 옛 파일이 함께 커밋된 것으로 보인다.
- 그 뒤로 main이 깨진 상태였지만, 이번 작업에서 전체 테스트를 돌리기 전까지 몰랐다.

## 해결
- 별도 이슈(#110)로 main부터 고쳤다. Feature Flag PR에 섞지 않았다.
- `@ServiceConnection`을 다시 빼고, 붙이지 않는 이유를 주석으로 남겨 재유입을 막았다.

```java
@Bean
// @ServiceConnection을 붙이지 않음: 붙이면 컨테이너에 직접 연결돼 Toxiproxy를 우회함 (#110)
// 연결 정보는 아래 mariadbProperties가 Toxiproxy 주소로 넣어 줌
MariaDBContainer mariadb(Network network) { ... }
```

## 배운 점
- **문서 PR이라도 PR 전에 바뀐 파일 목록을 본다.** 문서 PR에 `.java`가 보이면 멈춘다.

```bash
git diff --stat main
```

- 6번 묶음에서는 "커밋 누락"을 겪었고, 이번에는 반대로 "의도치 않은 포함"이었다. 둘 다 PR 전 `git status`·`git diff --stat main`으로 잡을 수 있다.
- 장애 테스트가 이상하게 통과·실패하면 "장애가 실제로 주입됐나"부터 본다.
- 실패가 이번 변경 때문인지는 **main에서 같은 테스트를 돌려** 가른다.
