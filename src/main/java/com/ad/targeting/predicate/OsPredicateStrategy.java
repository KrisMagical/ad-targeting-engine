package com.ad.targeting.predicate;

import com.ad.targeting.model.TargetingCondition;
import com.ad.targeting.model.UserProfile;
import org.springframework.stereotype.Component;

/** Operating-system targeting predicate, for example Android, iOS or Windows. */
@Component
public class OsPredicateStrategy implements DimensionPredicateStrategy {

    @Override
    public TargetingCondition.Dimension getDimension() {
        return TargetingCondition.Dimension.OS;
    }

    @Override
    public boolean test(UserProfile profile, TargetingCondition condition) {
        if (profile.getOs() == null) return false;
        return condition.evaluate(profile.getOs());
    }
}
