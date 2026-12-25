package com.uni.coinpremium.premium.adapter.in.web.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SymbolPathTest {

    @Test
    @DisplayName("앞뒤 공백을 지우고 대문자로 바꾼다")
    void trimsAndUppercases() {
        assertThat(SymbolPath.normalize(" btc ")).isEqualTo("BTC");
    }

    @Test
    @DisplayName("영문·숫자가 아니거나, 비었거나, 20자를 넘으면 거절한다")
    void rejectsInvalidFormat() {
        for (String symbol : new String[]{"BTC-KRW", "비트코인", " ", "A".repeat(21)}) {
            assertThatThrownBy(() -> SymbolPath.normalize(symbol))
                    .as("symbol=%s", symbol)
                    .isInstanceOf(InvalidSymbolException.class);
        }
    }

    @Test
    @DisplayName("거절할 때 메시지에 입력값을 넣지 않는다")
    void doesNotEchoInput() {
        assertThatThrownBy(() -> SymbolPath.normalize("<script>"))
                .message().doesNotContain("script");
    }
}
