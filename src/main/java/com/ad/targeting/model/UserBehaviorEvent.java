package com.ad.targeting.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户行为事件 - Kafka 消息模型
 *
 * 用于 "数据采集 → 流式计算 → 在线检索" 闭环链路：
 *   1. 广告展示时产生 IMPRESSION 事件
 *   2. 用户点击时产生 CLICK 事件
 *   3. 用户执行动作时产生 ACTION 事件
 *   4. Kafka Consumer 消费事件，更新 CTR → eCPM
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserBehaviorEvent {

    public enum EventType {
        IMPRESSION,   // 广告展示
        CLICK,        // 广告点击
        ACTION        // 动作执行
    }

    private EventType eventType;

    private String adId;

    private String targetingId;

    private String userId;

    private List<String> matchedKeywords;

    private LocalDateTime timestamp;

    private boolean isAction;

    private Ad.BillingType billingType;

    private double bidPrice;
}
