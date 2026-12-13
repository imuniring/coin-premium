package com.uni.coinpremium.gateway.admin;

import com.uni.coinpremium.gateway.apikey.ApiKeyRole;
import java.time.Instant;

/**
 * POST /admin/api-keys 요청 본문
 * 예: {"name": "모바일 앱", "role": "CLIENT", "expiresAt": "2027-12-31T00:00:00Z"}
 *
 * @param expiresAt 생략하면 무기한
 */
public record IssueApiKeyRequest(String name, ApiKeyRole role, Instant expiresAt) {
}
