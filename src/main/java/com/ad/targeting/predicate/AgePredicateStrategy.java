package com.ad.targeting.predicate;

import com.ad.targeting.model.TargetingCondition;
import com.ad.targeting.model.UserProfile;
import org.springframework.stereotype.Component;

/**
 * 年龄定向策略
 *
 * 谓词定义：
 *   P_age(user) = (user.age ∈ [minAge, maxAge])
 *
 * 支持 BTW（区间）和 GTE/LTE 运算
 */
@Component
public class AgePredicateStrategy implements DimensionPredicateStrategy {

    @Override
    public TargetingCondition.Dimension getDimension() {
        return TargetingCondition.Dimension.AGE;
    }

    @Override
    public boolean test(UserProfile profile, TargetingCondition condition) {
        if (profile.getAge() == null) return false;

        int age = profile.getAge();

        switch (condition.getOperator()) {
            case BTW: {
                int min = Integer.parseInt(condition.getValue());
                int max = Integer.parseInt(condition.getValueTo());
                return age >= min && age <= max;
            }
            case GTE:
                return age >= Integer.parseInt(condition.getValue());
            case LTE:
                return age <= Integer.parseInt(condition.getValue());
            case EQ:
                return age == Integer.parseInt(condition.getValue());
            case IN: {
                String[] ages = condition.getValue().split(",");
                for (String a : ages) {
                    if (age == Integer.parseInt(a.trim())) return true;
                }
                return false;
            }
            default:
                return false;
        }
    }
}
