# 030. .env에 한 줄 추가했는데 환경변수가 없다고 나옴 (마지막 줄 줄바꿈 없음)

- 날짜: 2026-12-07
- 관련: #121, ADR 0035

## 증상
`.env`에 `GATEWAY_DB_PASSWORD`를 추가하고 컨테이너를 다시 만든 뒤 init 스크립트를 실행했는데, 변수가 없다고 멈췄다.

```
$ echo 'GATEWAY_DB_PASSWORD=...' >> .env
$ docker compose up -d mariadb
$ docker exec coin-mariadb bash /docker-entrypoint-initdb.d/01-gateway-db.sh
/docker-entrypoint-initdb.d/01-gateway-db.sh: line 9: GATEWAY_DB_PASSWORD: GATEWAY_DB_PASSWORD 환경변수가 필요합니다 (.env)
```

## 원인
**`.env`의 마지막 줄 끝에 줄바꿈이 없었다.** `>>`는 파일 끝에 그대로 덧붙이므로 새 줄이 생기지 않고 마지막 줄에 이어 붙었다.

```
KOREAEXIM_API_KEY=발급받은키GATEWAY_DB_PASSWORD=...   ← 한 줄
```

1. Docker Compose는 이 줄을 `KOREAEXIM_API_KEY` 하나로 읽었다. `GATEWAY_DB_PASSWORD`는 정의되지 않아 빈 값으로 컨테이너에 들어갔다.
2. 스크립트의 `${GATEWAY_DB_PASSWORD:?...}`는 빈 값도 "없음"으로 보고 멈췄다.
3. 덤으로 `KOREAEXIM_API_KEY` 값 뒤에 글자가 붙어 환율 API 키가 망가졌다. 이 상태로 collector를 재시작했다면 환율 수집이 실패했을 것이다.

저장소의 `.env.example`도 마지막 줄바꿈이 없어, 이를 복사해 만든 `.env`가 같은 상태였다.

값을 출력하지 않고 줄 구조만 확인하는 방법:
```bash
tail -c 1 .env | xxd                 # 0a(줄바꿈)가 아니면 줄바꿈 없음
cut -d= -f1 .env                     # 줄마다 변수 이름만
```

## 해결
붙은 줄을 둘로 나누고(값은 그대로), 컨테이너를 다시 만들었다.

```bash
docker compose up -d mariadb
docker exec coin-mariadb bash -c 'echo ${#GATEWAY_DB_PASSWORD}'   # 값 대신 글자 수로 확인
docker exec coin-mariadb bash /docker-entrypoint-initdb.d/01-gateway-db.sh
# [init] coin_gateway 데이터베이스·gateway 사용자 준비 완료
```

## 배운 점
- `>>`는 기존 파일이 줄바꿈으로 끝난다고 가정한다. 끝이 확실하지 않으면 앞에 줄바꿈을 넣거나(`printf '\nKEY=...\n' >> .env`) 편집기로 연다.
- 비밀값이 든 파일은 값을 출력하지 않고 구조(변수 이름, 글자 수)로 확인한다.
- `.env.example` 끝 줄바꿈을 리팩토링 목록에 추가한다.
