# 024. Docker가 없는 마운트 폴더를 root로 만들어 파일을 못 만듦

- 날짜: 2026-11-30
- 관련: #109, ADR 0032

## 증상
- flagd 컨테이너가 뜨자마자 종료됐다 (`Exited (1)`). curl은 `Connection refused`.

```
fatal  sync provider Init returned error: error adding watcher /etc/flagd/flags.flagd.json:
       open /etc/flagd/flags.flagd.json: no such file or directory
```

- IntelliJ에서 `config/flagd/flags.flagd.json`을 만들려고 하니 `Cannot Create File` 오류가 났다. 파일명 문제처럼 보였다.

## 원인
- `config/flagd` 폴더가 없는 상태에서 `docker compose up`을 먼저 실행했다.
- Docker는 bind mount 원본 폴더가 없으면 **root 권한으로 빈 폴더를 만든다.**
- WSL 안의 프로젝트를 Windows IntelliJ로 편집하면 일반 사용자 권한이라, root 폴더 안에 파일을 만들 수 없다.
- 컨테이너 쪽에서는 마운트된 폴더가 비어 있어 "파일 없음"으로 죽었다.

```bash
ls -la config/
# drwxr-xr-x  root root  flagd   ← Docker가 만든 폴더
```

## 해결
```bash
sudo chown -R $USER:$USER config/flagd     # 폴더 주인을 내 계정으로
# IntelliJ에서 flags.flagd.json 생성
docker compose up -d --force-recreate flagd
```

## 배운 점
- 마운트할 파일·폴더를 **먼저 만들고** 컨테이너를 띄운다.
- "파일 없음"과 "파일을 못 만듦"이 같이 보이면 `ls -la`로 소유자부터 본다.
- 설정 파일은 파일 하나가 아니라 폴더째 마운트한다. 에디터가 새 파일로 바꿔치기 저장하면, 파일 단위 마운트는 옛 파일을 붙잡고 있어 변경이 안 보일 수 있다.
