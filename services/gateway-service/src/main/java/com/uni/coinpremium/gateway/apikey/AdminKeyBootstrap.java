package com.uni.coinpremium.gateway.apikey;

import com.uni.coinpremium.gateway.apikey.ApiKeys.IssuedKey;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * gateway가 뜰 때 한 번: 환경변수의 원문을 첫 ADMIN 키로 등록한다
 *
 * 등록하는 경우는 하나뿐: 유효한(ACTIVE) ADMIN 키가 하나도 없고, 같은 지문도 DB에 없을 때
 * - 이미 ADMIN이 있으면 건너뜀 → 환경변수를 지우는 걸 깜빡해도 두 번째 ADMIN이 몰래 생기지 않음
 * - 같은 지문이 있으면 건너뜀 → 폐기해 둔 bootstrap 키가 재시작으로 되살아나지 않음
 * - ADMIN을 모두 잃었다면 "새" 원문을 넣고 재시작하면 복구됨
 *
 * 원문은 DB·로그 어디에도 남기지 않는다 (지문과 prefix만)
 */
@Component
public class AdminKeyBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminKeyBootstrap.class);

    private final AdminKeyBootstrapProperties properties;
    private final ApiKeyRepository repository;
    private final Clock clock;

    public AdminKeyBootstrap(AdminKeyBootstrapProperties properties, ApiKeyRepository repository, Clock clock) {
        this.properties = properties;
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (properties.enabled()) {
            bootstrap(properties.adminKey());
        }
    }

    /**
     * @return 새로 등록했으면 true, 건너뛰었으면 false
     * @throws IllegalStateException 형식이 틀린 원문 (기동을 멈춰 설정 실수를 바로 알게 함)
     */
    public boolean bootstrap(String rawKey) {
        if (!ApiKeys.isWellFormed(rawKey)) {
            // 값은 메시지·로그에 넣지 않음
            throw new IllegalStateException("GATEWAY_BOOTSTRAP_ADMIN_KEY 형식이 올바르지 않습니다 (cp_live_ + 43자).");
        }
        IssuedKey key = new IssuedKey(rawKey, ApiKeys.prefix(rawKey), ApiKeys.hash(rawKey));
        Instant now = clock.instant();

        if (repository.findByHash(key.hash()).isPresent()) {
            log.info("[bootstrap] 이미 등록된 키라 건너뜀 prefix={} (GATEWAY_BOOTSTRAP_ADMIN_KEY는 지워도 됨)", key.prefix());
            return false;
        }
        if (repository.hasActiveAdmin(now)) {
            log.info("[bootstrap] 유효한 ADMIN 키가 이미 있어 건너뜀 prefix={} (GATEWAY_BOOTSTRAP_ADMIN_KEY는 지워도 됨)",
                    key.prefix());
            return false;
        }
        try {
            ApiKey saved = repository.save(key, properties.adminName(), ApiKeyRole.ADMIN, null, now);
            log.warn("[bootstrap] 첫 ADMIN 키 등록 id={} prefix={} - 이제 GATEWAY_BOOTSTRAP_ADMIN_KEY를 .env에서 지우세요",
                    saved.id(), saved.prefix());
            return true;
        } catch (DuplicateKeyException e) {
            // gateway 여러 대가 동시에 뜨면 다른 쪽이 먼저 넣었을 수 있음 (key_hash UNIQUE)
            log.info("[bootstrap] 다른 인스턴스가 먼저 등록함 prefix={}", key.prefix());
            return false;
        }
    }
}
