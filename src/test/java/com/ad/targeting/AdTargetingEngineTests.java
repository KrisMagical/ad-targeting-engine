package com.ad.targeting;

import com.ad.targeting.bidding.EcpmCalculator;
import com.ad.targeting.index.AdIndexManager;
import com.ad.targeting.model.Ad;
import com.ad.targeting.model.TargetingCondition;
import com.ad.targeting.model.UserProfile;
import com.ad.targeting.predicate.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 广告定向引擎集成测试
 *
 * 验证代码逻辑符合离散数学和软件工学规范
 */
@SpringBootTest(properties = "ad-engine.demo.dataset-size=4")
class AdTargetingEngineTests {

    @Autowired
    private TruthTableEvaluator truthTableEvaluator;

    @Autowired
    private EcpmCalculator ecpmCalculator;

    @Autowired
    private List<DimensionPredicateStrategy> strategies;

    // ═══════════════════════════════════════════════════
    // 测试组1: 真值表驱动定向判定
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("真值表: 位置匹配 - 北京用户应命中北京定向广告")
    void testLocationMatch_Beijing() {
        UserProfile user = UserProfile.builder()
                .userId("test-user-001")
                .location(new UserProfile.Location("北京", "北京", "中国"))
                .build();

        TargetingCondition condition = TargetingCondition.builder()
                .dimension(TargetingCondition.Dimension.LOCATION)
                .operator(TargetingCondition.Operator.IN)
                .value("city:北京,city:上海")
                .build();

        TruthTableEvaluator.TargetingResult result =
                truthTableEvaluator.evaluate(List.of(condition), user);

        assertTrue(result.matched(), "北京用户应命中北京定向广告");
        logTruthTableResult("位置匹配-北京", result);
    }

    @Test
    @DisplayName("真值表: 位置不匹配 - 成都用户不应命中北京定向广告")
    void testLocationMismatch_Chengdu() {
        UserProfile user = UserProfile.builder()
                .userId("test-user-002")
                .location(new UserProfile.Location("成都", "四川", "中国"))
                .build();

        TargetingCondition condition = TargetingCondition.builder()
                .dimension(TargetingCondition.Dimension.LOCATION)
                .operator(TargetingCondition.Operator.IN)
                .value("city:北京,city:上海")
                .build();

        TruthTableEvaluator.TargetingResult result =
                truthTableEvaluator.evaluate(List.of(condition), user);

        assertFalse(result.matched(), "成都用户不应命中北京定向广告");
    }

    @Test
    @DisplayName("真值表: 多条件AND - 全部满足时命中")
    void testMultiCondition_AllMatch() {
        UserProfile user = UserProfile.builder()
                .userId("test-user-003")
                .location(new UserProfile.Location("北京", "北京", "中国"))
                .age(25)
                .gender("M")
                .device("MOBILE")
                .build();

        List<TargetingCondition> conditions = List.of(
                TargetingCondition.builder()
                        .dimension(TargetingCondition.Dimension.LOCATION)
                        .operator(TargetingCondition.Operator.IN)
                        .value("city:北京")
                        .logicalOp(TargetingCondition.LogicalOp.AND)
                        .build(),
                TargetingCondition.builder()
                        .dimension(TargetingCondition.Dimension.AGE)
                        .operator(TargetingCondition.Operator.BTW)
                        .value("18").valueTo("30")
                        .logicalOp(TargetingCondition.LogicalOp.AND)
                        .build(),
                TargetingCondition.builder()
                        .dimension(TargetingCondition.Dimension.GENDER)
                        .operator(TargetingCondition.Operator.EQ)
                        .value("M")
                        .build()
        );

        TruthTableEvaluator.TargetingResult result =
                truthTableEvaluator.evaluate(conditions, user);

        assertTrue(result.matched(), "所有条件满足时应命中");
    }

    @Test
    @DisplayName("真值表: 多条件AND - 任一不满足时未命中")
    void testMultiCondition_PartialMatch() {
        UserProfile user = UserProfile.builder()
                .userId("test-user-004")
                .location(new UserProfile.Location("北京", "北京", "中国"))
                .age(45)  // 超出 [18, 30] 范围
                .gender("M")
                .device("MOBILE")
                .build();

        List<TargetingCondition> conditions = List.of(
                TargetingCondition.builder()
                        .dimension(TargetingCondition.Dimension.LOCATION)
                        .operator(TargetingCondition.Operator.IN)
                        .value("city:北京")
                        .logicalOp(TargetingCondition.LogicalOp.AND)
                        .build(),
                TargetingCondition.builder()
                        .dimension(TargetingCondition.Dimension.AGE)
                        .operator(TargetingCondition.Operator.BTW)
                        .value("18").valueTo("30")
                        .build()
        );

        TruthTableEvaluator.TargetingResult result =
                truthTableEvaluator.evaluate(conditions, user);

        assertFalse(result.matched(), "年龄条件不满足时不应命中");
    }

    @Test
    @DisplayName("真值表: 空条件 - 无条件时应全部命中")
    void testEmptyCondition() {
        UserProfile user = UserProfile.builder().userId("test-user-005").build();

        TruthTableEvaluator.TargetingResult result =
                truthTableEvaluator.evaluate(List.of(), user);

        assertTrue(result.matched(), "空条件列表应全部命中");
    }

    // ═══════════════════════════════════════════════════
    // 测试组2: 位运算验证
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("位运算: 维度位掩码唯一性")
    void testBitmaskUniqueness() {
        java.util.Set<Integer> bitmasks = new java.util.HashSet<>();
        for (TargetingCondition.Dimension dim : TargetingCondition.Dimension.values()) {
            int mask = dim.getBitmask();
            assertTrue(bitmasks.add(mask),
                    "维度 " + dim.name() + " 的位掩码 " + mask + " 与其他维度冲突");
        }
        // 验证每个mask只有一个bit被设置
        for (TargetingCondition.Dimension dim : TargetingCondition.Dimension.values()) {
            assertEquals(1, Integer.bitCount(dim.getBitmask()),
                    dim.name() + " 的位掩码应有且仅有一个bit");
        }
    }

    @Test
    @DisplayName("位运算: AND/OR/NOT 运算正确性")
    void testBitOperations() {
        int loc = TargetingCondition.Dimension.LOCATION.getBitmask();  // 1
        int age = TargetingCondition.Dimension.AGE.getBitmask();       // 2

        assertEquals(3, loc | age);

        assertEquals(1, (loc | age) & loc);

        assertEquals(0xFE, (~loc) & 0xFF);
    }

    // ═══════════════════════════════════════════════════
    // 测试组3: eCPM 计算
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("eCPM: CPM广告计算")
    void testEcpm_CPM() {
        double ecpm = ecpmCalculator.calculateBaseEcpm(Ad.BillingType.CPM, 5.0, 0, 0, 0);
        assertEquals(5.0, ecpm, 0.001, "CPM广告eCPM应等于baseCPM");
    }

    @Test
    @DisplayName("eCPM: CPC广告计算")
    void testEcpm_CPC() {
        // eCPM = price × CTR × 1000 = 0.25 × 0.002 × 1000 = 0.5
        double ecpm = ecpmCalculator.calculateBaseEcpm(Ad.BillingType.CPC, 0.25, 1000, 2, 0);
        assertEquals(0.5, ecpm, 0.001, "CPC广告eCPM计算错误");
    }

    @Test
    @DisplayName("eCPM: CPA广告计算")
    void testEcpm_CPA() {
        // eCPM = price × CTR × actionRate × 1000 = 3.0 × 0.002 × 0.1 × 1000 = 0.6
        double ecpm = ecpmCalculator.calculateBaseEcpm(Ad.BillingType.CPA, 3.0, 1000, 2, 0);
        assertEquals(0.0, ecpm, 0.001, "CPA广告无动作时eCPM应为0");
    }

    @Test
    @DisplayName("eCPM: 加权计算")
    void testEcpm_Weighted() {
        double finalEcpm = ecpmCalculator.calculateFinalEcpm(5.0, 0.5);
        // finalEcpm = 1.0 × 5.0 + 0.5 × 0.5 = 5.25
        assertEquals(5.25, finalEcpm, 0.001);
    }

    @Test
    @DisplayName("eCPM: 附加值计算 (max+min)/2")
    void testAdditionValue() {
        double avg = ecpmCalculator.calculateAdditionValue(0.3, 0.7, 0.5, 0.8);
        // max=0.8, min=0.3, avg=(0.8+0.3)/2=0.55
        assertEquals(0.55, avg, 0.001);
    }

    @Test
    @DisplayName("eCPM: CTR更新 (EMA)")
    void testCtrUpdate() {
        double updated = ecpmCalculator.updateCtr(0.002, 5, 1000, 0.3);
        // instantCtr = 5/1000 = 0.005
        // updated = 0.3 × 0.005 + 0.7 × 0.002 = 0.0015 + 0.0014 = 0.0029
        assertEquals(0.0029, updated, 0.0001);
    }

    @Test
    @DisplayName("eCPM: 零展示时使用默认CTR")
    void testEcpm_ZeroViews() {
        double ecpm = ecpmCalculator.calculateBaseEcpm(Ad.BillingType.CPC, 0.25, 0, 0, 0);
        assertEquals(0.5, ecpm, 0.001);
    }

    // ═══════════════════════════════════════════════════
    // 测试组4: 策略模式
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("策略: 所有维度策略已注册")
    void testAllStrategiesRegistered() {
        assertTrue(strategies.size() >= 6, "至少应注册6个维度策略");
    }

    // ═══════════════════════════════════════════════════
    // 测试组5: 位置模型
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("位置模型: Token生成")
    void testLocationTokenGeneration() {
        UserProfile.Location loc = new UserProfile.Location("北京", "北京", "中国");
        List<String> tokens = loc.toLocationTokens();

        assertEquals(3, tokens.size());
        assertTrue(tokens.contains("city:北京"));
        assertTrue(tokens.contains("province:北京"));
        assertTrue(tokens.contains("country:中国"));
    }

    @Test
    @DisplayName("位置模型: 空位置返回空列表")
    void testEmptyLocationTokens() {
        UserProfile.Location loc = new UserProfile.Location(null, null, null);
        List<String> tokens = loc.toLocationTokens();
        assertTrue(tokens.isEmpty());
    }

    private void logTruthTableResult(String testName, TruthTableEvaluator.TargetingResult result) {
        System.out.println("\n[" + testName + "]");
        System.out.println(result.toTruthTableReport());
    }
}
