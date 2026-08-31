package com.ad.targeting.bidding;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 统一 eCPM 竞价排序模型
 *
 * ══════════════════════════════════════════════════════════════
 * 离散数学与经济学基础
 * ══════════════════════════════════════════════════════════════
 *
 * 1. 价格归一化（Price Normalization）：
 *
 *    三种计费模式统一转换为 eCPM（估算千次展示收益），使不同计费模式的广告
 *    可以在同一维度上进行公平竞价。
 *
 *    (a) CPM 广告（按展示计费）:
 *        eCPM = baseCPM
 *        无需转换，直接使用广告主设置的 CPM 价格
 *
 *    (b) CPC 广告（按点击计费）:
 *        eCPM = price × CTR × 1000
 *        其中 CTR = clicks / views（点击率）
 *        例: price=$0.25, CTR=0.002 → eCPM = 0.25 × 0.002 × 1000 = $0.50
 *
 *    (c) CPA 广告（按动作计费）:
 *        eCPM = price × CTR × actionRate × 1000
 *        其中 actionRate = actions / clicks（动作执行概率）
 *        例: price=$3.00, CTR=0.002, actionRate=0.1 → eCPM = 0.002×0.1×3×1000 = $0.60
 *
 * 2. 加权评分排序（Weighted Scoring）：
 *
 *    finalEcpm = α × baseEcpm + β × additionEcpm
 *
 *    其中:
 *      α = baseWeight (基础 eCPM 权重，默认 1.0)
 *      β = additionWeight (内容附加值权重，默认 0.5)
 *      baseEcpm = 归一化后的基础 eCPM
 *      additionEcpm = 内容匹配带来的附加值
 *
 *    通过 Redis ZINTERSTORE 命令配合 WEIGHTS 参数实现：
 *      ZINTERSTORE dest 2 baseEcpmZset additionEcpmZset WEIGHTS α β AGGREGATE SUM
 *
 * 3. 附加值近似计算：
 *
 *    当广告与页面有多个匹配单词时，取 (max + min) / 2 作为综合附加值
 *    （见 AdIndexManager.zsetUnion 的数学证明）
 * ══════════════════════════════════════════════════════════════
 */
@Slf4j
@Component
public class EcpmCalculator {

    @Value("${ad-engine.ecpm.base-weight:1.0}")
    private double baseWeight;

    @Value("${ad-engine.ecpm.addition-weight:0.5}")
    private double additionWeight;

    @Value("${ad-engine.ecpm.default-ctr:0.002}")
    private double defaultCtr;

    @Value("${ad-engine.ecpm.default-action-rate:0.1}")
    private double defaultActionRate;

    public double calculateBaseEcpm(com.ad.targeting.model.Ad.BillingType billingType,
                                    double bidPrice, long views, long clicks, long actions) {
        double ecpm;

        switch (billingType) {
            case CPM:
                // CPM广告: eCPM = baseCPM
                ecpm = bidPrice;
                log.debug("[eCPM] CPM广告: eCPM = {}", bidPrice);
                break;

            case CPC:
                // CPC广告: eCPM = price × CTR × 1000
                // CTR = clicks / views，避免除零使用默认CTR
                double ctr = (views > 0) ? (double) clicks / views : defaultCtr;
                ecpm = bidPrice * ctr * 1000;
                log.debug("[eCPM] CPC广告: price={} × CTR={} × 1000 = {}", bidPrice, ctr, ecpm);
                break;

            case CPA:
                // CPA广告: eCPM = price × CTR × actionRate × 1000
                double ctrForCpa = (views > 0) ? (double) clicks / views : defaultCtr;
                double actionRate = (clicks > 0) ? (double) actions / clicks : defaultActionRate;
                ecpm = bidPrice * ctrForCpa * actionRate * 1000;
                log.debug("[eCPM] CPA广告: price={} × CTR={} × actionRate={} × 1000 = {}",
                        bidPrice, ctrForCpa, actionRate, ecpm);
                break;

            default:
                ecpm = 0.0;
        }

        return Math.max(ecpm, 0.0); // eCPM 不能为负
    }

    public double calculateFinalEcpm(double baseEcpm, double additionValue) {
        double finalEcpm = baseWeight * baseEcpm + additionWeight * additionValue;
        log.debug("[eCPM] 最终得分: {}×{} + {}×{} = {}",
                baseWeight, baseEcpm, additionWeight, additionValue, finalEcpm);
        return finalEcpm;
    }

    public double calculateAdditionValue(double... values) {
        if (values == null || values.length == 0) {
            return 0.0;
        }
        if (values.length == 1) {
            return values[0];
        }

        double max = Double.NEGATIVE_INFINITY;
        double min = Double.POSITIVE_INFINITY;
        for (double v : values) {
            if (v > max) max = v;
            if (v < min) min = v;
        }

        double avg = (max + min) / 2.0;
        log.debug("[eCPM] 附加值计算: max={}, min={}, avg={}", max, min, avg);
        return avg;
    }

    public double updateCtr(double oldCtr, long newClicks, long newViews, double smoothingFactor) {
        if (newViews <= 0) return oldCtr;
        double instantCtr = (double) newClicks / newViews;
        double updatedCtr = smoothingFactor * instantCtr + (1 - smoothingFactor) * oldCtr;
        log.debug("[eCPM] CTR更新: {} → {} (instant={}, α={})", oldCtr, updatedCtr, instantCtr, smoothingFactor);
        return updatedCtr;
    }

    public double getBaseWeight() { return baseWeight; }
    public double getAdditionWeight() { return additionWeight; }
}
