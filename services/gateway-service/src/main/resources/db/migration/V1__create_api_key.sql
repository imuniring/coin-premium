-- API Key (원문은 저장하지 않고 해시만 저장, 시각은 UTC)
CREATE TABLE api_key (
    id          BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    key_prefix  VARCHAR(16)   NOT NULL,   -- 사람이 알아보는 앞부분 (예: cp_live_a1b2c3d4), 로그·목록 표시용
    key_hash    CHAR(64)      NOT NULL,   -- 키 전체의 SHA-256 (16진수 64자), 요청마다 이 값으로 조회
    name        VARCHAR(100)  NOT NULL,   -- 누구에게 준 키인지 (예: 모바일 앱, 내부 배치)
    role        VARCHAR(20)   NOT NULL,   -- CLIENT / ADMIN
    created_at  DATETIME(6)   NOT NULL,
    expires_at  DATETIME(6)   NULL,       -- 비어 있으면 무기한
    revoked_at  DATETIME(6)   NULL,       -- 폐기 시각, 비어 있으면 유효
    CONSTRAINT uk_api_key_hash UNIQUE (key_hash)
);
