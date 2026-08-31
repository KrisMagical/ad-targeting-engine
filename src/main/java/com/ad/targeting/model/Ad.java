package com.ad.targeting.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 广告实体模型
 *
 * 对应 Redis 存储结构：
 *   Hash:   ad:detail:{adId}          → 广告元数据
 *   Set:    ad:idx:location:{location} → 位置反向索引 (member=adId)
 *   Set:    ad:idx:word:{word}         → 内容反向索引 (member=adId)
 *   ZSet:   ad:ecpm:base               → 基础 eCPM (score=eCPM, member=adId)
 *   ZSet:   ad:ecpm:word:{word}        → 单词附加值 (score=附加值, member=adId)
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Ad {
    private String adId;

    private String title;

    private String description;

    private String advertiser;

    public enum BillingType {
        CPM,    // eCPM = baseCPM
        CPC,    // eCPM = price × CTR × 1000
        CPA     // eCPM = price × CTR × actionRate × 1000
    }

    private BillingType billingType;

    /**
     * 广告出价（单位：元）
     * CPM → 每千次展示价格
     * CPC → 每次点击价格
     * CPA → 每次动作价格
     */
    private double bidPrice;

    //预算上限（元） 
    private double budget;
    //定向条件列表 
    private List<TargetingCondition> targetingConditions;

    //广告关键词（用于内容匹配）
    private List<String> keywords;

    private List<String> locations;

    private long views;

    private long clicks;

    private long actions;

    private AdStatus status;

    private LocalDateTime createdAt;

    private LocalDateTime expireAt;

    public enum AdStatus {
        ACTIVE,    // 投放中
        PAUSED,    // 暂停
        EXHAUSTED, // 预算耗尽
        EXPIRED    // 已过期
    }
}
