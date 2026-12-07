package com.uni.coinpremium.gateway.apikey;

import static org.assertj.core.api.Assertions.assertThat;

import com.uni.coinpremium.gateway.apikey.ApiKeys.IssuedKey;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ApiKeysTest {

    @Test
    @DisplayName("새 키는 cp_live_ + 43자 형식이고, 표시용 앞부분은 16자")
    void generatedKeyFormat() {
        IssuedKey key = ApiKeys.generate();

        assertThat(key.raw()).startsWith("cp_live_").hasSize(51);
        assertThat(ApiKeys.isWellFormed(key.raw())).isTrue();
        assertThat(key.prefix()).hasSize(16).isEqualTo(key.raw().substring(0, 16));
    }

    @Test
    @DisplayName("키를 만들 때마다 다른 값이 나온다 (무작위)")
    void generatedKeysAreUnique() {
        Set<String> raws = new HashSet<>();
        for (int i = 0; i < 1_000; i++) {
            raws.add(ApiKeys.generate().raw());
        }
        assertThat(raws).hasSize(1_000);
    }

    @Test
    @DisplayName("지문은 SHA-256 16진수 64자이고, 같은 키는 항상 같은 지문")
    void hashIsDeterministicSha256() {
        // 설명에 쓴 예: SHA-256("cp_live_abc123") = d93dfd...
        assertThat(ApiKeys.hash("cp_live_abc123"))
                .isEqualTo("d93dfd552f199dc1e70d0afe6b835b62a8e678fe3597c402bbc4c9f710c88ae2");

        IssuedKey key = ApiKeys.generate();
        assertThat(key.hash()).hasSize(64).isEqualTo(ApiKeys.hash(key.raw()));
    }

    @Test
    @DisplayName("지문을 키 자리에 넣으면 '지문의 지문'이 되어 원래 지문과 다르다")
    void hashOfHashDiffers() {
        IssuedKey key = ApiKeys.generate();

        assertThat(ApiKeys.hash(key.hash())).isNotEqualTo(key.hash());
        assertThat(ApiKeys.isWellFormed(key.hash())).isFalse();   // 형식 검사에서 먼저 걸러짐
    }

    @Test
    @DisplayName("형식이 틀린 값은 걸러낸다")
    void rejectsMalformed() {
        assertThat(ApiKeys.isWellFormed(null)).isFalse();
        assertThat(ApiKeys.isWellFormed("")).isFalse();
        assertThat(ApiKeys.isWellFormed("cp_live_short")).isFalse();
        assertThat(ApiKeys.isWellFormed("sk_live_" + "a".repeat(43))).isFalse();   // 다른 접두어
        assertThat(ApiKeys.isWellFormed("cp_live_" + "a".repeat(42) + "!")).isFalse();   // 허용 안 된 문자
    }

    @Test
    @DisplayName("IssuedKey를 문자열로 찍어도 원문이 나오지 않는다")
    void toStringHidesRaw() {
        IssuedKey key = ApiKeys.generate();

        assertThat(key.toString()).doesNotContain(key.raw()).contains(key.prefix());
    }
}
