package com.uni.coinpremium.gateway.admin;

/**
 * POST /admin/api-keys/{id}/rotate 요청 본문 (생략 가능)
 * 예: {"graceSeconds": 3600} → 옛 키는 1시간 뒤 만료, 0이면 바로 만료
 *
 * @param graceSeconds 생략하면 기본값 (gateway.api-key.rotation.default-grace)
 */
public record RotateApiKeyRequest(Long graceSeconds) {
}
