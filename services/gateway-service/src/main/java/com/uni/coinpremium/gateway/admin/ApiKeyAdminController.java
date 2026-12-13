package com.uni.coinpremium.gateway.admin;

import com.uni.coinpremium.gateway.apikey.ApiKey;
import com.uni.coinpremium.gateway.apikey.ApiKeyService;
import com.uni.coinpremium.gateway.apikey.ApiKeyService.IssuedApiKey;
import com.uni.coinpremium.gateway.apikey.ApiKeyService.RotatedApiKey;
import com.uni.coinpremium.gateway.security.ApiKeyPrincipal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 키 관리 API (ADMIN 전용: SecurityConfig의 /admin/** 규칙이 여기 오기 전에 막는다)
 * - premium으로 보내지 않고 gateway가 직접 응답한다 (라우트는 /v1/** 만)
 */
@RestController
@RequestMapping("/admin/api-keys")
public class ApiKeyAdminController {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyAdminController.class);

    private final ApiKeyService service;
    private final Clock clock;

    public ApiKeyAdminController(ApiKeyService service, Clock clock) {
        this.service = service;
        this.clock = clock;
    }

    /** 발급: 201 + 원문 한 번. Cache-Control: no-store로 중간 캐시·브라우저가 응답을 저장하지 않게 한다 */
    @PostMapping
    public ResponseEntity<IssuedApiKeyResponse> issue(@RequestBody IssueApiKeyRequest request,
                                                      @AuthenticationPrincipal ApiKeyPrincipal admin) {
        IssuedApiKey issued = service.issue(request.name(), request.role(), request.expiresAt());
        ApiKey key = issued.key();
        // 누가(by) 누구에게 줬는지 남긴다. 원문은 로그에 없음
        log.info("[admin] 키 발급 id={} prefix={} name={} role={} expiresAt={} by={}",
                key.id(), key.prefix(), key.name(), key.role(), key.expiresAt(), admin.prefix());
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(IssuedApiKeyResponse.of(issued));
    }

    /** 목록: 상태는 지금 시각으로 계산 (만료는 DB를 바꾸지 않고 시간이 지나면 저절로 EXPIRED) */
    @GetMapping
    public List<ApiKeyResponse> list() {
        Instant now = clock.instant();
        return service.list().stream()
                .map(key -> ApiKeyResponse.of(key, now))
                .toList();
    }

    /** 폐기: 200 + 바뀐 상태. 이 gateway에서는 바로 401, 다른 gateway에서는 최대 cache-ttl 뒤 401 */
    @PostMapping("/{id}/revoke")
    public ApiKeyResponse revoke(@PathVariable long id, @AuthenticationPrincipal ApiKeyPrincipal admin) {
        ApiKey key = service.revoke(id, admin.id());
        log.info("[admin] 키 폐기 id={} prefix={} name={} by={}", key.id(), key.prefix(), key.name(), admin.prefix());
        return ApiKeyResponse.of(key, clock.instant());
    }

    /** 교체: 201 + 새 키 원문 한 번 + 옛 키의 만료 시각. 본문은 생략 가능 (기본 유예) */
    @PostMapping("/{id}/rotate")
    public ResponseEntity<RotatedApiKeyResponse> rotate(@PathVariable long id,
                                                        @RequestBody(required = false) RotateApiKeyRequest request,
                                                        @AuthenticationPrincipal ApiKeyPrincipal admin) {
        Duration grace = request == null || request.graceSeconds() == null
                ? null
                : Duration.ofSeconds(request.graceSeconds());
        RotatedApiKey rotated = service.rotate(id, grace);
        log.info("[admin] 키 교체 oldId={} newId={} newPrefix={} oldExpiresAt={} by={}",
                rotated.oldKey().id(), rotated.newKey().key().id(), rotated.newKey().key().prefix(),
                rotated.oldKey().expiresAt(), admin.prefix());
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(RotatedApiKeyResponse.of(rotated, clock.instant()));
    }
}
