package com.ad.targeting.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 定向条件模型 - 基于谓词逻辑（Predicate Logic）抽象
 *
 * 设计原理：
 * 每个定向条件本质上是一个命题（Proposition），可以表示为：
 *   P(x) = true  当且仅当 用户属性 x 满足该条件的约束
 *
 * 多维定向条件之间的逻辑关系：
 *   - AND（合取）：所有条件必须同时满足 → P₁ ∧ P₂ ∧ ... ∧ Pₙ
 *   - OR （析取）：满足任一条件即可   → P₁ ∨ P₂ ∨ ... ∨ Pₙ
 *   - NOT（否定）：条件取反          → ¬P
 *
 * 通过位运算（Bitwise Operation）实现真值表驱动判定：
 *   每个谓词映射到一个比特位，判定结果为一个位向量（Bit Vector）
 *   最终通过 AND/OR 位运算得出定向命中结果
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TargetingCondition {

    public enum Dimension {
        LOCATION(0, "地理位置"),
        AGE(1, "年龄"),
        GENDER(2, "性别"),
        DEVICE(3, "设备类型"),
        OS(4, "操作系统"),
        KEYWORD(5, "关键词"),
        TIME_SLOT(6, "投放时段"),
        USER_INTEREST(7, "用户兴趣");

        private final int bitPosition;
        private final String description;

        Dimension(int bitPosition, String description) {
            this.bitPosition = bitPosition;
            this.description = description;
        }

        public int getBitmask() {
            return 1 << bitPosition;
        }

        public int getBitPosition() {
            return bitPosition;
        }

        public String getDescription() {
            return description;
        }

        public static Dimension fromBitPosition(int bitPosition) {
            for (Dimension d : values()) {
                if (d.bitPosition == bitPosition) return d;
            }
            throw new IllegalArgumentException("Unknown bit position: " + bitPosition);
        }
    }

    /**
     * 操作符枚举 - 对应谓词逻辑中的关系算子
     *
     * EQ  → 等于     (x = v)
     * NEQ → 不等于   (x ≠ v)
     * IN  → 属于集合 (∃v ∈ S: x = v)
     * NIN → 不属于集合 (∀v ∈ S: x ≠ v)
     * GTE → 大于等于 (x ≥ v)
     * LTE → 小于等于 (x ≤ v)
     * BTW → 区间内   (v₁ ≤ x ≤ v₂)
     */
    public enum Operator {
        EQ,     // equals
        NEQ,    // not equals
        IN,     // in set
        NIN,    // not in set
        GTE,    // greater than or equals
        LTE,    // less than or equals
        BTW     // between
    }

    /**
     * 逻辑连接词 - 对应布尔代数中的逻辑运算
     *
     * AND → 合取（∧）: P ∧ Q = true 当且仅当 P=true 且 Q=true
     * OR  → 析取（∨）: P ∨ Q = true 当且仅当 P=true 或 Q=true
     * NOT → 否定（¬）: ¬P = true 当且仅当 P=false
     */
    public enum LogicalOp {
        AND,    // ∧ 合取
        OR,     // ∨ 析取
        NOT     // ¬ 否定
    }

    //定向维度 
    private Dimension dimension;
    // 操作符 
    private Operator operator;

    //目标值（字符串形式，支持多种类型解析
    private String value;

    // 附加值（用于 BTW 区间等场景
    private String valueTo;

    // 与下一个条件的逻辑关系
    private LogicalOp logicalOp;

    public boolean evaluate(String userValue) {
        if (userValue == null) return false;

        try {
            switch (operator) {
                case EQ:
                    return userValue.equals(value);
                case NEQ:
                    return !userValue.equals(value);
                case IN: {
                    String[] allowedValues = value.split(",");
                    for (String v : allowedValues) {
                        if (userValue.trim().equals(v.trim())) return true;
                    }
                    return false;
                }
                case NIN: {
                    String[] excludedValues = value.split(",");
                    for (String v : excludedValues) {
                        if (userValue.trim().equals(v.trim())) return false;
                    }
                    return true;
                }
                case GTE:
                    return Double.parseDouble(userValue) >= Double.parseDouble(value);
                case LTE:
                    return Double.parseDouble(userValue) <= Double.parseDouble(value);
                case BTW:
                    double dUser = Double.parseDouble(userValue);
                    return dUser >= Double.parseDouble(value) && dUser <= Double.parseDouble(valueTo);
                default:
                    return false;
            }
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
