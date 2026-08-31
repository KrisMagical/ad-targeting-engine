package com.ad.targeting.kafka;

import com.ad.targeting.bidding.EcpmCalculator;
import com.ad.targeting.index.AdIndexManager;
import com.ad.targeting.model.Ad;
import com.ad.targeting.model.UserBehaviorEvent;
import com.ad.targeting.service.AdTargetingService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 用户行为事件消费者
 *
 * ══════════════════════════════════════════════════════════════
 * 数据流转闭环
 * ══════════════════════════════════════════════════════════════
 *
 * 本模块实现了 "数据采集 → 流式计算 → 在线检索" 的闭环链路：
 *
 *   ┌──────────┐    Kafka     ┌───────────┐    Redis     ┌───────────┐
 *   │ 用户行为  │ ──────────→ │  Consumer  │ ──────────→ │ eCPM权重   │
 *   │ (展示/   │  IMPRESSION │  消费事件   │  更新CTR    │ 更新       │
 *   │  点击/   │  CLICK      │  计算eCPM  │  写入ZSet   │           │
 *   │  动作)   │  ACTION     │           │            │           │
 *   └──────────┘             └───────────┘             └───────────┘
 *
 * 消费逻辑：
 * 1. IMPRESSION → 增加展示计数，每100次触发 eCPM 更新
 * 2. CLICK      → 增加点击计数，立即触发 eCPM 更新
 * 3. ACTION     → 增加动作计数，更新 CPA 相关 eCPM
 *
 * CTR 更新算法（指数移动平均 EMA）：
 *   CTR_new = α × CTR_instant + (1 - α) × CTR_old
 *   α = 0.3（平滑因子）
 * ══════════════════════════════════════════════════════════════
 */
@Slf4j
@Component
public class BehaviorEventConsumer {

    private static final double SMOOTHING_FACTOR = 0.3;

    private final AdIndexManager indexManager;
    private final EcpmCalculator ecpmCalculator;
    private final AdTargetingService targetingService;
    private final ObjectMapper objectMapper;

    private final java.util.Map<String, Double> ctrCache = new java.util.concurrent.ConcurrentHashMap<>();

    public BehaviorEventConsumer(AdIndexManager indexManager,
                                  EcpmCalculator ecpmCalculator,
                                  AdTargetingService targetingService) {
        this.indexManager = indexManager;
        this.ecpmCalculator = ecpmCalculator;
        this.targetingService = targetingService;
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
    }

    @org.springframework.kafka.annotation.KafkaListener(
            topics = "ad-behavior-events",
            groupId = "ad-targeting-group",
            autoStartup = "${ad-engine.kafka.enabled:false}",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void consumeEvent(String message,
                              org.springframework.kafka.support.Acknowledgment ack) {
        try {
            UserBehaviorEvent event = objectMapper.readValue(message, UserBehaviorEvent.class);

            switch (event.getEventType()) {
                case IMPRESSION -> handleImpression(event);
                case CLICK -> handleClick(event);
                case ACTION -> handleAction(event);
            }

            // 手动确认消息
            if (ack != null) {
                ack.acknowledge();
            }

        } catch (JsonProcessingException e) {
            log.error("[Consumer] 消息解析失败: {}", message, e);
            if (ack != null) ack.acknowledge(); // 跳过无法解析的消息
        } catch (Exception e) {
            log.error("[Consumer] 事件处理异常", e);
        }
    }

    private void handleImpression(UserBehaviorEvent event) {
        String adId = event.getAdId();
        long views = indexManager.getViewCount(adId);

        // 每100次展示触发一次 CTR 更新
        if (views > 0 && views % 100 == 0) {
            log.info("[Consumer] 广告 {} 展示达 {} 次，触发CTR更新", adId, views);
            targetingService.updateEcpm(adId);
        }
    }

    private void handleClick(UserBehaviorEvent event) {
        String adId = event.getAdId();

        // 获取最新统计
        long views = indexManager.getViewCount(adId);
        long clicks = indexManager.getClickCount(adId);

        if (views > 0) {
            // 使用 EMA 更新 CTR
            double oldCtr = ctrCache.getOrDefault(adId, ecpmCalculator.calculateBaseEcpm(
                    event.getBillingType(), event.getBidPrice(), 100, 0, 0) / (event.getBidPrice() * 1000));
            double instantCtr = (double) clicks / views;
            double newCtr = ecpmCalculator.updateCtr(
                    oldCtr > 0 ? oldCtr : instantCtr, clicks, views, SMOOTHING_FACTOR);

            ctrCache.put(adId, newCtr);

            // 实时更新 eCPM
            targetingService.updateEcpm(adId);

            log.info("[Consumer] 广告 {} CTR更新: instant={}, ema={}", adId, instantCtr, newCtr);
        }
    }

    private void handleAction(UserBehaviorEvent event) {
        String adId = event.getAdId();
        log.info("[Consumer] 广告 {} 动作事件", adId);

        // CPA 广告需要更新动作相关统计
        // 实时更新 eCPM
        targetingService.updateEcpm(adId);
    }
}
