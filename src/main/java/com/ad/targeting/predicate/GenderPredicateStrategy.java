package com.ad.targeting.predicate;

import com.ad.targeting.model.TargetingCondition;
import com.ad.targeting.model.UserProfile;
import org.springframework.stereotype.Component;

/**
 * 性别定向策略
 *
 * 谓词定义：
 *   P_gender(user) = (user.gender ∈ targetGenders)
 */
@Component
public class GenderPredicateStrategy implements DimensionPredicateStrategy {

    @Override
    public TargetingCondition.Dimension getDimension() {
        return TargetingCondition.Dimension.GENDER;
    }

    @Override
    public boolean test(UserProfile profile, TargetingCondition condition) {
        if (profile.getGender() == null) return false;
        return condition.evaluate(profile.getGender());
    }
}
