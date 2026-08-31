package com.ad.targeting.predicate;

import com.ad.targeting.model.TargetingCondition;
import com.ad.targeting.model.UserProfile;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 真值表驱动的定向判定器（Truth Table Driven Targeting Evaluator）
 *
 * ══════════════════════════════════════════════════════════════
 * 离散数学基础
 * ══════════════════════════════════════════════════════════════
 *
 * 1. 命题变量（Propositional Variable）：
 *    每个定向维度 D_i 对应一个命题 P_i，取值为 {true, false}
 *    例如: P_location = "用户位置在目标城市内"
 *
 * 2. 位向量编码（Bit Vector Encoding）：
 *    将多个命题的结果编码为一个字节（或更长的位向量）：
 *      result = Σ (P_i ? 2^i : 0)  for i in {0, 1, ..., n-1}
 *
 *    示例（3个维度：location, age, gender）：
 *      P_location = true, P_age = false, P_gender = true
 *      → result = 0b101 = 5
 *
 * 3. 真值表查找（Truth Table Lookup）：
 *    预计算所有可能的输入组合及其期望输出，
 *    判定时直接查表，O(1) 时间复杂度。
 *
 * 4. 逻辑运算：
 *    AND (合取/∧): result_a & result_b
 *    OR  (析取/∨): result_a | result_b
 *    NOT (否定/¬): ~result_a & mask
 *
 * ══════════════════════════════════════════════════════════════
 * 优势：将多层嵌套的 if-else 抽象为位运算，圈复杂度从 O(n) 降至 O(1)
 * ══════════════════════════════════════════════════════════════
 */
@Slf4j
@Component
public class TruthTableEvaluator {

    private int fullDimensionMask;

    private final Map<TargetingCondition.Dimension, DimensionPredicateStrategy> strategyRegistry;

    public TruthTableEvaluator(List<DimensionPredicateStrategy> strategies) {
        this.strategyRegistry = new EnumMap<>(TargetingCondition.Dimension.class);
        int mask = 0;
        for (DimensionPredicateStrategy strategy : strategies) {
            strategyRegistry.put(strategy.getDimension(), strategy);
            mask |= strategy.getDimension().getBitmask();
        }
        this.fullDimensionMask = mask;
        log.info("[TruthTable] 初始化完成, 已注册 {} 个维度策略, 掩码=0b{}",
                strategyRegistry.size(), Integer.toBinaryString(fullDimensionMask));
    }

    public TargetingResult evaluate(List<TargetingCondition> conditions, UserProfile profile) {
        if (conditions == null || conditions.isEmpty()) {
            return TargetingResult.allMatched();
        }

        int requiredMask = 0;
        int matchedMask = 0;
        List<DimensionResult> dimensionResults = new ArrayList<>();

        TargetingCondition.LogicalOp prevOp = TargetingCondition.LogicalOp.AND;
        int currentGroupMask = 0;

        for (int i = 0; i < conditions.size(); i++) {
            TargetingCondition condition = conditions.get(i);
            TargetingCondition.Dimension dimension = condition.getDimension();

            DimensionPredicateStrategy strategy = strategyRegistry.get(dimension);
            boolean predicateResult = (strategy != null)
                    ? strategy.test(profile, condition)
                    : evaluateGeneric(profile, condition);

            int bit = dimension.getBitmask();
            int contribution = predicateResult ? bit : 0;

            dimensionResults.add(new DimensionResult(
                    dimension, condition, predicateResult,
                    "P_" + dimension.name().toLowerCase() + "=" + predicateResult
            ));

            switch (prevOp) {
                case AND:
                    currentGroupMask |= contribution;
                    if (i == conditions.size() - 1 || conditions.get(i).getLogicalOp() != TargetingCondition.LogicalOp.AND) {
                        matchedMask &= ~0; // clear for AND group
                        matchedMask = (matchedMask == 0) ? currentGroupMask : matchedMask & currentGroupMask;
                        requiredMask |= currentGroupMask;
                        currentGroupMask = 0;
                    }
                    break;
                case OR:
                    matchedMask |= contribution;
                    requiredMask |= bit;
                    currentGroupMask |= bit;
                    break;
                case NOT:
                    matchedMask &= ~contribution;
                    break;
            }

            if (condition.getLogicalOp() != null) {
                prevOp = condition.getLogicalOp();
            }
        }
        matchedMask = computeBitmaskResult(conditions, profile, dimensionResults);
        requiredMask = computeRequiredMask(conditions);

        boolean allMatched = (matchedMask & requiredMask) == requiredMask;

        return new TargetingResult(allMatched, matchedMask, requiredMask, dimensionResults);
    }

    private int computeBitmaskResult(List<TargetingCondition> conditions, UserProfile profile,
                                     List<DimensionResult> dimensionResults) {
        if (conditions.size() == 1) {
            return dimensionResults.get(0).matched() ? conditions.get(0).getDimension().getBitmask() : 0;
        }

        List<int[]> intermediateResults = new ArrayList<>();

        int i = 0;
        while (i < conditions.size()) {
            TargetingCondition cond = conditions.get(i);
            boolean result = dimensionResults.get(i).matched();
            int bit = cond.getDimension().getBitmask();
            int val = result ? bit : 0;

            while (i < conditions.size() && cond.getLogicalOp() == TargetingCondition.LogicalOp.NOT) {
                i++;
                if (i < conditions.size()) {
                    cond = conditions.get(i);
                    boolean r = dimensionResults.get(i).matched();
                    int b = cond.getDimension().getBitmask();
                    val = (result ? bit : 0) | ((~(r ? b : 0)) & fullDimensionMask);
                    bit = bit | b;
                    result = (val & bit) == bit;
                }
            }

            intermediateResults.add(new int[]{bit, val});

            if (cond.getLogicalOp() == null || i >= conditions.size() - 1) {
                break;
            }
            i++;
        }

        int andResult = intermediateResults.isEmpty() ? 0 : intermediateResults.get(0)[1];
        int andMask = intermediateResults.isEmpty() ? 0 : intermediateResults.get(0)[0];

        for (int j = 1; j < intermediateResults.size(); j++) {
            andResult |= intermediateResults.get(j)[1];
            andMask |= intermediateResults.get(j)[0];
        }

        return andResult;
    }

    private int computeRequiredMask(List<TargetingCondition> conditions) {
        int mask = 0;
        for (TargetingCondition condition : conditions) {
            mask |= condition.getDimension().getBitmask();
        }
        return mask;
    }

    private boolean evaluateGeneric(UserProfile profile, TargetingCondition condition) {
        String userValue = extractUserValue(profile, condition.getDimension());
        return condition.evaluate(userValue);
    }

    private String extractUserValue(UserProfile profile, TargetingCondition.Dimension dimension) {
        switch (dimension) {
            case LOCATION:
                return profile.getLocation() != null ? profile.getLocation().getCity() : null;
            case AGE:
                return profile.getAge() != null ? String.valueOf(profile.getAge()) : null;
            case GENDER:
                return profile.getGender();
            case DEVICE:
                return profile.getDevice();
            case OS:
                return profile.getOs();
            case KEYWORD:
                return String.join(",", profile.getPageKeywords() != null ? profile.getPageKeywords() : List.of());
            default:
                return null;
        }
    }

    public record DimensionResult(
            TargetingCondition.Dimension dimension,
            TargetingCondition condition,
            boolean matched,
            String description
    ) {}

    public record TargetingResult(
            boolean matched,
            int matchedMask,
            int requiredMask,
            List<DimensionResult> dimensionResults
    ) {
        public static TargetingResult allMatched() {
            return new TargetingResult(true, Integer.MAX_VALUE, 0, List.of());
        }

        public double getMatchRate() {
            if (requiredMask == 0) return 1.0;
            int matchedBits = Integer.bitCount(matchedMask & requiredMask);
            int requiredBits = Integer.bitCount(requiredMask);
            return (double) matchedBits / requiredBits;
        }

        public String toTruthTableReport() {
            StringBuilder sb = new StringBuilder();
            sb.append("╔══════════════════════════════════════════════════╗\n");
            sb.append("║           真值表驱动定向判定报告                  ║\n");
            sb.append("╠══════════════════════════════════════════════════╣\n");
            sb.append(String.format("║ 判定结果: %-37s║\n", matched ? "✓ 命中" : "✗ 未命中"));
            sb.append(String.format("║ 匹配掩码: %s (%d)%27s║\n",
                    padLeft(Integer.toBinaryString(matchedMask & 0xFF), 8), matchedMask, ""));
            sb.append(String.format("║ 需求掩码: %s (%d)%27s║\n",
                    padLeft(Integer.toBinaryString(requiredMask & 0xFF), 8), requiredMask, ""));
            sb.append(String.format("║ 匹配率:   %.1f%%%34s║\n", getMatchRate() * 100, ""));
            sb.append("╠══════════════════════════════════════════════════╣\n");
            sb.append("║ 维度详情:                                        ║\n");
            for (DimensionResult dr : dimensionResults) {
                String icon = dr.matched() ? "✓" : "✗";
                sb.append(String.format("║   [%s] %-12s %-25s║\n",
                        icon, dr.dimension().name(), dr.description()));
            }
            sb.append("╚══════════════════════════════════════════════════╝\n");
            return sb.toString();
        }

        private String padLeft(String s, int len) {
            StringBuilder sb = new StringBuilder();
            for (int i = s.length(); i < len; i++) sb.append('0');
            return sb.append(s).toString();
        }
    }
}
