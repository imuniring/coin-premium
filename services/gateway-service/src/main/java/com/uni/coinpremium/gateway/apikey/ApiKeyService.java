package com.uni.coinpremium.gateway.apikey;

import com.uni.coinpremium.gateway.apikey.ApiKeys.IssuedKey;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * API Key 발급·조회 (키 관리 API의 실제 일)
 *
 * 호텔 카드키 비유: 프런트가 새 카드를 만들어 손님에게 한 번 건네고,
 * 장부(DB)에는 카드 번호 대신 지문과 앞자리만 적는다 → 나중에 "카드 번호 다시 알려 주세요"는 불가능
 */
@Service
public class ApiKeyService {

    static final int NAME_MAX_LENGTH = 100;   // api_key.name VARCHAR(100)

    private final ApiKeyRepository repository;
    private final Clock clock;

    public ApiKeyService(ApiKeyRepository repository, Clock clock) {
        this.repository = repository;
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
     * 막 발급한 키: 저장된 정보 + 원문 (원문은 응답으로 한 번만)
     */
    public record IssuedApiKey(ApiKey key, String raw) {

        @Override
        public String toString() {
            return "IssuedApiKey[id=" + key.id() + ", prefix=" + key.prefix() + "]";   // 로그에 찍혀도 원문 없음
        }
    }
}
