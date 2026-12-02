# 029. 플래그 파일을 바꿔도 flagd가 옛날 값으로 답함 (파일 감시 영구 중단)

- 날짜: 2026-12-02
- 관련: #115, ADR 0032

## 증상
`config/flagd/flags.flagd.json`에서 `backfill-enabled`를 `"defaultVariant": "off"`로 저장했는데 백필이 계속 실행됐다.
앱에 `[flag] 플래그 변경` 로그가 없었고, flagd에 직접 물어도 옛날 값(on)이 나왔다.

```
$ grep -A4 '"backfill-enabled"' config/flagd/flags.flagd.json
      "defaultVariant": "off"                      ← 디스크: off

$ docker cp coin-flagd:/etc/flagd/flags.flagd.json - | tar -xO | grep -A4 '"backfill-enabled"'
      "defaultVariant": "off"                      ← 컨테이너 안: off

$ curl -s -X POST http://127.0.0.1:8013/flagd.evaluation.v1.Service/ResolveBoolean \
    -H 'Content-Type: application/json' -d '{"flagKey":"backfill-enabled","context":{}}'
{"value":true, "reason":"STATIC", "variant":"on"}  ← flagd의 답: on
```

파일은 컨테이너까지 전달됐지만 **flagd가 다시 읽지 않았다.** 컨테이너는 44시간째 떠 있었다.

## 원인
**플래그 파일이 1초 넘게 사라지면 flagd(v0.19.0)의 파일 감시가 영구히 멈춘다.**

flagd 로그(이틀 전):
```
08:47:20Z info   filepath event: /etc/flagd/flags.flagd.json REMOVE
08:47:21Z error  error restoring watcher, file may have been deleted: ... no such file or directory
08:47:21Z error  Error fetching /etc/flagd/flags.flagd.json: ... no such file or directory
08:47:21Z error  error setting state: unmarshalling flags map: unexpected end of JSON input
(이후 이틀 동안 파일 이벤트 0건)
```

같은 시각 git 기록:
```
2026-11-30 17:47:19  checkout: moving from feat/109-feature-flag-infra to main
2026-11-30 17:47:26  checkout: moving from main to fix/110-testcontainers-mariadb-proxy
```

1. #109 브랜치에서 **플래그 파일이 없던 main**(#112 머지 전)으로 전환하자 git이 파일을 지웠다.
2. flagd는 REMOVE 이벤트를 받고 **1초 뒤 한 번만** 감시 복구를 시도했다. 그때도 파일이 없어 실패했고, 다시 시도하지 않았다.
3. 이후 브랜치를 오가며 파일은 돌아왔지만 감시는 돌아오지 않았다. flagd는 마지막으로 읽은 정의(전부 on)로 계속 답했다.
4. 상태 설정 실패로 빈 정의를 쓰지는 않았다. 마지막 정상 정의를 유지했기 때문에 겉보기엔 멀쩡했다.

에러는 그 순간 한 번만 남고, 그 뒤로는 아무 로그도 없다.

**어제는 됐던 이유**: 다른 PC(노트북)의 flagd 컨테이너는 감시가 정상이었다. 감시가 끊긴 컨테이너는 데스크탑에만 있었다.

## 재현 (2026-12-02, #117)
떠 있는 flagd에서 파일을 2초 동안 치웠다가 되돌리자 같은 에러가 났다.

```bash
mv config/flagd/flags.flagd.json /tmp/flags.bak; sleep 2; mv /tmp/flags.bak config/flagd/flags.flagd.json
docker logs coin-flagd --since 1m 2>&1 | grep -i "restoring watcher"
# error restoring watcher, file may have been deleted: ... no such file or directory
```

## 해결
flagd를 재시작해 파일을 다시 읽고 감시를 다시 건다.

```bash
docker restart coin-flagd
```

| 시각 | 앱 로그 | 의미 |
| --- | --- | --- |
| 12:48:39 | `[flag] flagd 연결 끊김 - 마지막으로 받은 값으로 평가 중` | 재시작 중에도 마지막 값으로 동작 |
| 12:48:44 | `[flag] flagd 연결 완료` | 재연결, 새 정의(off) 수신 |
| 12:50:30 | `[backfill] 플래그 off - 이번 회차 건너뜀` | off 반영 |
| 12:52:38 | `[flag] 플래그 변경 - [backfill-enabled]` | on으로 저장 → 감지됨 (감시 복구 확인) |

**재연결 중에 바뀐 값은 `플래그 변경` 로그 없이 반영된다.** 12:48:44에 on → off로 바뀌었지만 `연결 완료`만 찍혔다. flagd provider는 연결이 끊겼다가 다시 붙을 때 받은 설정을 "변경" 이벤트가 아니라 READY로 전달한다 (`FlagdProvider.onProviderEvent`: 이전 상태가 READY가 아니면 CONFIGURATION_CHANGED가 READY로 넘어감).

## 배운 점
- **플래그를 바꾼 뒤에는 flagd가 새 값을 답하는지 curl로 확인한다.** 앱 로그만으로는 알 수 없다. 감시가 끊겨도 에러가 계속 나지 않고, 재연결로 반영된 값은 `플래그 변경` 로그도 없다.
- flagd가 떠 있는 동안 **플래그 파일이 지워질 수 있는 작업**(파일이 없는 브랜치로 전환, `git stash` 등)을 했다면 flagd를 재시작한다.
- PC를 옮겨 작업을 시작할 때 오래 떠 있던 컨테이너는 상태를 모른다. `docker ps`로 가동 시간을 보고, flagd는 재시작해도 부담이 없다 (앱은 마지막 값으로 버틴다).
- 테스트·스크립트로 플래그 파일을 바꿀 때는 **임시 파일에 쓴 뒤 바꿔치기**한다 (에디터와 같은 방식). `FlagdOutageTest`를 처음 만들 때 내용을 덮어쓰는 방식(비운 뒤 쓰기)을 썼더니, 이후 변경이 반영되지 않는 테스트가 생겼다. 에러 로그 없이 flagd가 이전 값을 답했다. 비워진 순간의 파일을 읽은 것으로 추정한다.
- **감시 중단 자동 감지는 만들지 않는다 (#117).** 지금은 flagd 한 대에 운영자가 손으로 바꾸는 킬 스위치라, "바꾼 뒤 curl로 확인" 절차로 충분하다. 플래그 저장소를 바꾸는 7단계(클라우드)에서 다시 본다.
