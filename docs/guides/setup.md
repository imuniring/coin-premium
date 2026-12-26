# 설치 가이드: 새 PC에서 처음 켜기

맥과 윈도우(WSL)에서 같은 순서로 따라 할 수 있다. 처음이면 1번부터, 이미 설치했다면 [평소에 쓰는 명령](#평소에-쓰는-명령)만 보면 된다.

## 1. 준비물

| 준비물 | 확인 | 설치 |
| --- | --- | --- |
| JDK 21 | `java -version` | Temurin 21 등. JAVA_HOME이 다른 버전이어도 Gradle은 21로 실행된다 |
| Docker + Compose | `docker compose version` | 맥: Docker Desktop. WSL: Docker Engine ([공식 문서](https://docs.docker.com/engine/install/ubuntu/)) |
| git, gh | `gh auth status` | 로그인은 `gh auth login` |
| jq | `jq --version` | 맥: `brew install jq` / WSL: `sudo apt install jq` |
| 수출입은행 인증키 | - | [Open API](https://www.koreaexim.go.kr/ir/HPHKIR020M01?apino=2&viewtype=C)에서 발급. 없으면 환율을 못 받아 김프가 계산되지 않는다 |

<details>
<summary>WSL에서만 필요한 것</summary>

- 저장소는 리눅스 폴더(`~/...`)에 받는다. `/mnt/c`는 느리다.
- Docker를 설치한 뒤 `sudo usermod -aG docker $USER`를 실행하고 WSL을 다시 켠다.
- Docker가 꺼져 있으면 `sudo service docker start`.
</details>

## 2. 코드 받기

```bash
git clone https://github.com/imuniring/coin-premium.git
cd coin-premium
```

회사 계정과 섞이는 PC라면 커밋 작성자를 이 저장소에만 따로 정한다.

```bash
git config user.name "이름"
git config user.email "개인 이메일"
```

## 3. 비밀값 채우기 (`.env`)

```bash
cp .env.example .env
```

`.env`를 열어 값을 바꾼다. 이 파일은 Git에 올라가지 않으므로 PC마다 새로 만든다.

| 이름 | 넣을 값 |
| --- | --- |
| `MARIADB_ROOT_PASSWORD`, `MARIADB_PASSWORD`, `GATEWAY_DB_PASSWORD` | 새 비밀번호. 이 PC에서만 쓰므로 자유롭게 정한다. 작은따옴표(`'`)는 쓰지 않는다 |
| `KOREAEXIM_API_KEY` | 발급받은 인증키 |
| `GATEWAY_BOOTSTRAP_ADMIN_KEY` | **지금은 비워 둔다** (6번에서 채움) |

비밀번호는 **4번을 실행하기 전에** 정한다. DB는 처음 켜질 때의 비밀번호로 만들어져서, 나중에 `.env`만 바꾸면 접속이 안 된다.

## 4. 인프라 켜기

```bash
docker compose up -d
docker compose ps
```

`coin-mariadb`, `coin-kafka`, `coin-valkey`, `coin-flagd`, `coin-kafka-ui` 다섯 개가 떠 있고, 앞의 세 개가 `healthy`가 될 때까지 기다린다 (1분 안팎).

gateway용 데이터베이스(`coin_gateway`)도 이때 자동으로 만들어진다.

> **예전에 만든 DB 데이터가 남아 있는 PC**라면 자동으로 만들어지지 않는다. 한 번만 직접 실행한다. 여러 번 실행해도 안전하다.
> ```bash
> docker exec coin-mariadb bash /docker-entrypoint-initdb.d/01-gateway-db.sh
> ```

## 5. 서비스 켜기

터미널을 세 개 열고 **이 순서대로** 하나씩 실행한다. 테이블은 서비스가 뜰 때 자동으로 만들어진다.

```bash
./gradlew :services:collector-service:bootRun   # 1. 시세 수집 (8082)
```
```bash
./gradlew :services:premium-service:bootRun     # 2. 김프 계산 (8081)
```
```bash
./gradlew :services:gateway-service:bootRun     # 3. 입구 (8083)
```

collector에 `[UPBIT] 연결 성공`과 `[BINANCE] 연결 성공`이 보이고, 아래 명령에 김프가 나오면 수집과 계산은 정상이다.

```bash
curl -s localhost:8081/v1/coins/BTC/premium | jq
```

켠 직후에는 시세와 환율이 모이기 전이라 503이 나올 수 있다. 10초쯤 뒤에 다시 해 본다.

## 6. 첫 ADMIN 키 만들기 (PC마다 한 번)

gateway는 API Key가 있어야 통과한다. 키를 발급하려면 ADMIN 키가 필요하므로, 맨 처음 ADMIN 키 하나만 환경변수로 등록한다.

**① 키를 만들어 `.env`에 넣는다.**

```bash
ADMIN_KEY="cp_live_$(openssl rand -base64 32 | tr '+/' '-_' | tr -d '=\n')"
TMP=$(mktemp)
grep -v '^GATEWAY_BOOTSTRAP_ADMIN_KEY=' .env > "$TMP"
echo "GATEWAY_BOOTSTRAP_ADMIN_KEY=$ADMIN_KEY" >> "$TMP"
cat "$TMP" > .env && rm "$TMP"
```

**② 키 원문을 보관한다.** DB에는 지문만 저장되어 **나중에 다시 볼 수 없다.**

```bash
# 맥: 키체인에 저장
security add-generic-password -a "$USER" -s coin-premium-admin-key -w "$ADMIN_KEY"
```

WSL에는 키체인이 없으므로 비밀번호 관리 앱에 저장한다. `echo "$ADMIN_KEY"`로 한 번 출력해 옮긴 뒤 `clear`로 화면을 지운다.

**③ gateway를 껐다 켠다.** 아래 로그가 보이면 등록된 것이다.

```
[bootstrap] 첫 ADMIN 키 등록 id=1 prefix=cp_live_... - 이제 GATEWAY_BOOTSTRAP_ADMIN_KEY를 .env에서 지우세요
```

**④ `.env`에서 원문을 지운다.**

```bash
TMP=$(mktemp)
sed 's/^GATEWAY_BOOTSTRAP_ADMIN_KEY=.*/GATEWAY_BOOTSTRAP_ADMIN_KEY=/' .env > "$TMP"
cat "$TMP" > .env && rm "$TMP"
```

## 7. 조회용 키를 발급해 호출하기

평소 조회에는 ADMIN 키 대신 CLIENT 키를 쓴다.

```bash
CLIENT_KEY=$(curl -s -X POST localhost:8083/admin/api-keys \
  -H "X-API-Key: $ADMIN_KEY" -H "Content-Type: application/json" \
  -d '{"name": "내 PC 확인용", "role": "CLIENT"}' | jq -r .key)

curl -i -H "X-API-Key: $CLIENT_KEY" localhost:8083/v1/coins/BTC/premium
```

`200`과 함께 `X-RateLimit-Remaining: 59`가 보이면 **설치가 끝났다.** 발급한 키의 원문도 이때 한 번만 볼 수 있다.

## 평소에 쓰는 명령

| 하고 싶은 일 | 명령 |
| --- | --- |
| 인프라 켜기 / 끄기 | `docker compose up -d` / `docker compose stop` |
| 서비스 끄기 | 실행 중인 터미널에서 `Ctrl + C` |
| 전체 테스트 | `./gradlew test` (Docker와 `.env`가 있으면 됨) |
| 맥에서 ADMIN 키 꺼내기 | `ADMIN_KEY=$(security find-generic-password -a "$USER" -s coin-premium-admin-key -w)` |
| 키 목록 | `curl -s -H "X-API-Key: $ADMIN_KEY" localhost:8083/admin/api-keys \| jq` |
| 키 폐기 | `curl -s -X POST -H "X-API-Key: $ADMIN_KEY" localhost:8083/admin/api-keys/{id}/revoke \| jq` |
| Kafka 메시지 보기 | http://localhost:8089 |
| premium API 문서 (Swagger) | http://localhost:8081/swagger-ui.html |

> `docker compose down -v`는 DB 데이터와 API Key까지 **모두 지운다.** 처음부터 다시 만들 때만 쓴다.

## 수집·보정 끄고 켜기 (Feature Flag)

`config/flagd/flags.flagd.json`에서 `defaultVariant`를 바꾸고 저장한다. 서비스를 다시 켤 필요는 없다.

| 플래그 | `"off"`로 하면 |
| --- | --- |
| `collect-upbit`, `collect-binance` | 그 거래소 수집을 멈춤 (최대 5초 뒤) |
| `backfill-enabled` | 빈 구간 보정을 쉼 (다음 10분 주기부터) |

- **`state`를 `DISABLED`로 바꾸면 꺼지지 않고 켜진다.** 끌 때는 반드시 `defaultVariant`를 `"off"`로 한다.
- 바꾼 뒤에는 flagd가 새 값을 답하는지 확인한다.

```bash
curl -s -X POST http://127.0.0.1:8013/flagd.evaluation.v1.Service/ResolveBoolean \
  -H 'Content-Type: application/json' -d '{"flagKey":"collect-upbit","context":{}}'
```

옛날 값이 나오면 `docker restart coin-flagd`. 브랜치를 오가다 플래그 파일이 잠깐 사라지면 flagd가 변경을 더는 알아채지 못할 수 있다 (트러블슈팅 029).

## 막혔을 때

| 증상 | 확인할 것 |
| --- | --- |
| 서비스가 `localhost:19092`에 연결하지 못함 | 인프라가 꺼져 있다. `docker compose up -d` |
| 김프가 계속 503 `MARKET_DATA_NOT_READY` | 응답의 `missing`을 본다. `FX_RATE`면 인증키, `UPBIT`·`BINANCE`면 collector 로그 |
| collector가 켜졌는데 연결 로그가 없음 | 다른 collector가 이미 리더다. 방금 강제로 껐다면 최대 20초 기다린다 |
| gateway가 DB 접속 오류로 안 뜸 | `coin_gateway`가 없다. 4번의 직접 실행 명령 |
| `.env`에 값을 넣었는데 없다고 나옴 | 앞줄에 붙었는지 본다. `cut -d= -f1 .env`로 이름만 확인 (트러블슈팅 030) |
| gateway가 401 | `X-API-Key` 헤더가 있는지, 이 PC에서 발급한 키인지. 키는 PC마다 다르다 |
| gateway가 429 | 1분 60번을 넘었다. `Retry-After`초 뒤에 다시 |
| `No qualifying bean ...`으로 빌드·테스트 실패 | 코드를 받은 직후라면 `./gradlew clean test` |
| 포트가 이미 사용 중 | 8081~8083, 3307, 6380, 8013, 8015, 8089, 19092를 쓰는 프로그램 (트러블슈팅 002, 007) |

ADMIN 키를 잃어버렸다면 로컬 DB에서 폐기 처리한 뒤 6번을 다시 한다.

```bash
docker exec -i coin-mariadb bash -c 'mariadb -ugateway -p"$GATEWAY_DB_PASSWORD" coin_gateway' <<'SQL'
UPDATE api_key SET revoked_at = UTC_TIMESTAMP() WHERE role = 'ADMIN' AND revoked_at IS NULL;
SQL
```

그 밖의 문제는 [트러블슈팅](../troubleshooting/README.md)에서 찾는다.
