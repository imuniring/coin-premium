package com.uni.coinpremium.gateway.apikey;

import com.uni.coinpremium.gateway.apikey.ApiKeys.IssuedKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API Key 발급·조회·폐기·교체 (키 관리 API의 실제 일)
 *
 * 호텔 카드키 비유: 프런트가 새 카드를 만들어 손님에게 한 번 건네고,
 * 장부(DB)에는 카드 번호 대신 지문과 앞자리만 적는다 → 나중에 "카드 번호 다시 알려 주세요"는 불가능
 */
@Service
public class ApiKeyService {

    static final int NAME_MAX_LENGTH = 100;   // api_key.name VARCHAR(100)

    private final ApiKeyRepository repository;
    private final ApiKeyLookup lookup;
    private final ApiKeyRotationProperties rotation;
    private final Clock clock;

    public ApiKeyService(ApiKeyRepository repository, ApiKeyLookup lookup,
                         ApiKeyRotationProperties rotation, Clock clock) {
        this.repository = repository;
        this.lookup = lookup;
        this.rotation = rotation;
        this.clock = clock;
    }

    /**
     * 새 키를 만들고 지문만 저장한다. 원문은 돌려주는 값에만 있다 (이 메서드가 끝나면 서버 어디에도 없음)
     *
     * @param expiresAt null이면 무기한
     */
    public IssuedApiKey issue(String name, ApiKeyRole role, Instant expiresAt) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty()) {
            throw new InvalidApiKeyRequestException("name은 비어 있을 수 없습니다.");
        }
        if (trimmed.length() > NAME_MAX_LENGTH) {
            throw new InvalidApiKeyRequestException("name은 " + NAME_MAX_LENGTH + "자 이하여야 합니다.");
        }
        if (role == null) {
            throw new InvalidApiKeyRequestException("role은 CLIENT 또는 ADMIN이어야 합니다.");
        }
        Instant now = clock.instant();
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            throw new InvalidApiKeyRequestException("expiresAt은 지금보다 뒤여야 합니다.");   // 만들자마자 못 쓰는 키 방지
        }

        IssuedKey key = ApiKeys.generate();
        ApiKey saved = repository.save(key, trimmed, role, expiresAt, now);
        return new IssuedApiKey(saved, key.raw());
    }

    /** 전체 목록 (발급 순서). 지문·원문은 ApiKey에 애초에 없다 */
    public List<ApiKey> list() {
        return repository.findAll();
    }

    /**
     * 폐기: revoked_at을 적고, 이 gateway의 캐시(경비원 수첩)에서 바로 지운다
     * - 이미 폐기된 키를 다시 폐기해도 성공 (같은 요청을 두 번 보내도 결과가 같음)
     * - 다른 gateway의 캐시는 지울 수 없어 최대 cache-ttl 늦게 반영 (ADR 0035, 0036)
     *
     * @param requestedBy 폐기를 요청한 ADMIN 키의 id: 지금 쓰고 있는 키를 스스로 폐기하는 실수를 막는다
     */
    public ApiKey revoke(long id, long requestedBy) {
        ApiKey key = find(id);
        if (id == requestedBy) {
            throw new InvalidApiKeyRequestException("지금 요청에 쓰고 있는 키는 폐기할 수 없습니다. 다른 ADMIN 키로 폐기하세요.");
        }
        if (key.revokedAt() == null) {
            repository.revoke(id, clock.instant());
        }
        lookup.evict(id);
        return find(id);
    }

    /**
     * 교체: 같은 이름·역할의 새 키를 발급하고, 옛 키는 유예 기간 뒤 만료되게 한다
     * - 유예 동안은 옛 키·새 키 둘 다 통과 → 클라이언트가 설정을 바꿀 시간
     * - 새 키는 옛 키의 원래 만료 시각을 물려받는다 (교체 = 같은 자격의 새 열쇠)
     * - 옛 키 만료 시각은 "원래 만료"와 "지금 + 유예" 중 빠른 쪽 (교체 때문에 수명이 늘어나지 않게)
     * - 새 키 저장과 옛 키 수정은 한 트랜잭션: 하나만 반영되는 일이 없게
     *
     * @param grace null이면 기본값
     */
    @Transactional
    public RotatedApiKey rotate(long id, Duration grace) {
        Duration effectiveGrace = grace == null ? rotation.defaultGrace() : grace;
        if (effectiveGrace.isNegative() || effectiveGrace.compareTo(rotation.maxGrace()) > 0) {
            throw new InvalidApiKeyRequestException(
                    "graceSeconds는 0 이상 " + rotation.maxGrace().toSeconds() + " 이하여야 합니다.");
        }
        ApiKey old = find(id);
        Instant now = clock.instant();
        ApiKey.Status status = old.statusAt(now);
        if (status != ApiKey.Status.ACTIVE) {
            throw new InvalidApiKeyRequestException("사용 중인 키만 교체할 수 있습니다. (현재 상태: " + status + ")");
        }

        IssuedKey fresh = ApiKeys.generate();
        ApiKey saved = repository.save(fresh, old.name(), old.role(), old.expiresAt(), now);

        Instant graceEnd = now.plus(effectiveGrace);
        Instant oldExpiresAt = old.expiresAt() != null && old.expiresAt().isBefore(graceEnd)
                ? old.expiresAt()
                : graceEnd;
        repository.expireAt(id, oldExpiresAt);
        lookup.evict(id);   // 수첩의 옛 정보(만료 없음)를 지워야 다음 요청부터 새 만료 시각으로 판단

        return new RotatedApiKey(new IssuedApiKey(saved, fresh.raw()), find(id));
    }

    private ApiKey find(long id) {
        return repository.findById(id).orElseThrow(() -> new ApiKeyNotFoundException(id));
    }

    /**
     * 막 발급한 키: 저장된 정보 + 원문 (원문은 응답으로 한 번만)
     */
    public record IssuedApiKey(ApiKey key, String raw) {

        @Override
        public String toString() {
            return "IssuedApiKey[id=" + key.id() + ", prefix=" + key.prefix() + "]";   // 로그에 찍혀도 원문 없음
        }
    }

    /** 교체 결과: 새 키(원문 포함)와 만료 시각이 바뀐 옛 키 */
    public record RotatedApiKey(IssuedApiKey newKey, ApiKey oldKey) {
    }
}
