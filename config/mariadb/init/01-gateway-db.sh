#!/bin/bash
# gateway 전용 데이터베이스와 사용자를 만든다. (여러 번 실행해도 안전)
# - 새 볼륨: MariaDB 컨테이너가 처음 데이터를 만들 때 /docker-entrypoint-initdb.d 안의 이 파일을 자동 실행
# - 이미 데이터가 있는 볼륨: 자동 실행되지 않으므로 한 번 직접 실행
#     docker exec coin-mariadb bash /docker-entrypoint-initdb.d/01-gateway-db.sh
# 주의: 비밀번호에 작은따옴표(')는 쓰지 않는다 (SQL 문자열이 깨짐)
set -euo pipefail

: "${GATEWAY_DB_PASSWORD:?GATEWAY_DB_PASSWORD 환경변수가 필요합니다 (.env)}"

mariadb -uroot -p"${MARIADB_ROOT_PASSWORD}" <<SQL
CREATE DATABASE IF NOT EXISTS coin_gateway CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'gateway'@'%' IDENTIFIED BY '${GATEWAY_DB_PASSWORD}';
GRANT ALL PRIVILEGES ON coin_gateway.* TO 'gateway'@'%';   -- coin_gateway 안에서만 권한 (coin_premium은 못 봄)
SQL

echo "[init] coin_gateway 데이터베이스·gateway 사용자 준비 완료"
