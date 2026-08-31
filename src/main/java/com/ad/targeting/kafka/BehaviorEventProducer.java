package com.ad.targeting.kafka;

import com.ad.targeting.model.UserBehaviorEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * 用户行为事件生产者
 *
 * 负责将广告展示/点击/动作事件发送到 Kafka
 *
 * Topic 设计：
 *   ad-behavior-events  → 统一行为事件 Topic
 *   Partition 策略：按 adId hash，保证同一广告的事件有序
 */
@Slf4j
@Component
public class BehaviorEventProducer {

    private static final String TOPIC = "ad-behavior-events";

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    @Value("${ad-engine.kafka.enabled:false}")
    private boolean enabled;

    public BehaviorEventProducer(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
    }

    public void sendImpressionEvent(UserBehaviorEvent event) {
        event.setEventType(UserBehaviorEvent.EventType.IMPRESSION);
        sendEvent(event);
    }

    public void sendClickEvent(UserBehaviorEvent event) {
        event.setEventType(UserBehaviorEvent.EventType.CLICK);
        sendEvent(event);
    }

    public void sendActionEvent(UserBehaviorEvent event) {
        event.setEventType(UserBehaviorEvent.EventType.ACTION);
        sendEvent(event);
    }

    private void sendEvent(UserBehaviorEvent event) {
        if (!enabled) {
            log.debug("[Kafka] 行为流未启用，跳过事件: adId={}, type={}",
                    event.getAdId(), event.getEventType());
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(event);
            kafkaTemplate.send(TOPIC, event.getAdId(), json)
                    .whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.error("[Kafka] 发送失败: adId={}, type={}",
                                    event.getAdId(), event.getEventType(), ex);
                        } else {
                            log.debug("[Kafka] 发送成功: adId={}, type={}, partition={}, offset={}",
                                    event.getAdId(), event.getEventType(),
                                    result.getRecordMetadata().partition(),
                                    result.getRecordMetadata().offset());
                        }
                    });
        } catch (JsonProcessingException e) {
            log.error("[Kafka] 序列化失败", e);
        }
    }
}
