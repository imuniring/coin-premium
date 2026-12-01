package com.uni.coinpremium.collector.adapter.in.collection;

import com.uni.coinpremium.collector.adapter.in.websocket.ExchangeWebSocketClient;
import com.uni.coinpremium.collector.application.port.out.CollectionSwitch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 거래소별 수집 상태 맞추기 (reconcile)
 * - 원하는 상태 = 리더인가 AND 플래그 on
 * - 지금 상태(WebSocket active)와 다르면 activate/deactivate로 맞춘다
 * - 언제 맞추나:
 *   1) 리더 획득/상실: LeaderElection 콜백으로 즉시 (리더 두 명 방지)
 *   2) 플래그 변경: 알려주는 곳이 없으므로 주기적으로 확인
 * - 판단은 reconcile() 한 곳에서만 한다
 * - LeaderElection을 직접 참조하지 않는다 (콜백으로 받은 리더 여부를 기억 → 빈 순환 의존 방지)
 */
@Component
public class CollectionReconciler {

    private static final Logger log = LoggerFactory.getLogger(CollectionReconciler.class);

    private final List<ExchangeWebSocketClient> clients;
    private final CollectionSwitch collectionSwitch;

    private volatile boolean leader;   // LeaderElection 콜백으로 갱신

    public CollectionReconciler(List<ExchangeWebSocketClient> clients, CollectionSwitch collectionSwitch) {
        this.clients = clients;
        this.collectionSwitch = collectionSwitch;
    }

    /** 리더가 됐을 때 (LeaderElection 콜백) */
    public void leaderGranted() {
        leader = true;
        reconcile();
    }

    /** 리더를 잃었을 때 (LeaderElection 콜백). 다음 주기를 기다리지 않고 바로 끈다 */
    public void leaderRevoked() {
        leader = false;
        reconcile();
    }

    /** 리더 콜백 스레드와 스케줄러 스레드가 동시에 부를 수 있어 한 번에 하나만 실행 */
    @Scheduled(fixedDelayString = "${collector.collection.reconcile-interval:PT5S}")
    public synchronized void reconcile() {
        for (ExchangeWebSocketClient client : clients) {
            try {
                reconcile(client);
            } catch (RuntimeException e) {
                // 한 거래소 실패가 다른 거래소 판단을 막지 않게
                log.warn("[collect] {} 상태 맞추기 실패", client.exchange(), e);
            }
        }
    }

    private void reconcile(ExchangeWebSocketClient client) {
        // 리더가 아니면 플래그는 볼 필요 없음
        boolean enabled = leader && collectionSwitch.isEnabled(client.exchange());
        boolean active = client.isActive();

        if (enabled && !active) {
            log.info("[collect] {} 수집 시작 - 리더 ∧ 플래그 on", client.exchange());
            client.activate();
        } else if (!enabled && active) {
            log.info("[collect] {} 수집 중단 - {}", client.exchange(), leader ? "플래그 off" : "리더 아님");
            client.deactivate();
        }
    }
}
