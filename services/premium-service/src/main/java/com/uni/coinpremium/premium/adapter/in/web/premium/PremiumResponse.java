package com.uni.coinpremium.premium.adapter.in.web.premium;

import com.uni.coinpremium.premium.application.service.PremiumSnapshot;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * GET /premium 응답
 */
public record PremiumResponse(
        String symbol,
        BigDecimal premiumRate,       // 김프 (%)
        @Schema(description = "true면 최신이 아닐 수 있는 값. 화면에 지연 표시를 하고, domestic·foreign의 tradedAt으로 얼마나 지났는지 확인")
        boolean stale,
        Market domestic,
        Market foreign,
        Fx exchangeRate,
        BigDecimal foreignPriceKrw,   // 해외 가격 원화 환산
        Instant calculatedAt
) {

    public record Market(String exchange, BigDecimal price, Instant tradedAt) {}

    public record Fx(BigDecimal rate, Instant publishedAt) {}

    static PremiumResponse from(PremiumSnapshot s) {
        return new PremiumResponse(
                s.premium().symbol(),
                s.premium().rate(),
                s.stale(),
                new Market(s.domestic().exchange(), s.domestic().price(), s.domestic().tradedAt()),
                new Market(s.foreign().exchange(), s.foreign().price(), s.foreign().tradedAt()),
                new Fx(s.fxRate().rate(), s.fxRate().publishedAt()),
                s.premium().foreignPriceKrw(),
                s.premium().calculatedAt()
        );
    }
}
