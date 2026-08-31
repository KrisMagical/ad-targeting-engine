package com.ad.targeting.predicate;

import com.ad.targeting.model.TargetingCondition;
import com.ad.targeting.model.UserProfile;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * 维度判定策略接口
 *
 * 策略模式（Strategy Pattern）+ 谓词逻辑（Predicate Logic）
 *
 * 每个策略实现对应一个定向维度的判定逻辑，表示为谓词函数：
 *   P_D: UserProfile × TargetingCondition → boolean
 *
 * 其中 D 是某个定向维度（如 LOCATION, AGE, GENDER 等）。
 * 谓词返回 true 表示用户满足该维度的定向条件。
 */
public interface DimensionPredicateStrategy {

    TargetingCondition.Dimension getDimension();
    boolean test(UserProfile profile, TargetingCondition condition);
}
