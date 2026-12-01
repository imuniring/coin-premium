package com.uni.coinpremium.collector.application.port.out;

import com.uni.coinpremium.contract.Exchange;

/**
 * 거래소별 수집 허용 여부 조회 포트 (구현: flagd 등)
 * - 수집 여부 = 리더인가 AND 이 포트가 true
 * - 조회 실패·연결 전 상태를 어떻게 답할지는 구현이 책임진다
 */
public interface CollectionSwitch {

    /** 이 거래소를 지금 수집해도 되는가 */
    boolean isEnabled(Exchange exchange);
}