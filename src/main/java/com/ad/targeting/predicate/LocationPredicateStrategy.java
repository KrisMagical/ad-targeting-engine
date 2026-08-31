package com.ad.targeting.predicate;

import com.ad.targeting.model.TargetingCondition;
import com.ad.targeting.model.UserProfile;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 地理位置定向策略
 *
 * 谓词定义：
 *   P_location(user) = (user.city ∈ allowedCities) ∨ (user.province ∈ allowedProvinces) ∨ (user.country ∈ allowedCountries)
 *
 * 支持 OR 语义：用户满足任一粒度的位置匹配即可
 */
@Slf4j
@Component
public class LocationPredicateStrategy implements DimensionPredicateStrategy {

    @Override
    public TargetingCondition.Dimension getDimension() {
        return TargetingCondition.Dimension.LOCATION;
    }

    @Override
    public boolean test(UserProfile profile, TargetingCondition condition) {
        if (profile.getLocation() == null) return false;

        UserProfile.Location loc = profile.getLocation();

        switch (condition.getOperator()) {
            case IN: {
                String[] targets = condition.getValue().split(",");
                for (String target : targets) {
                    target = target.trim();
                    if (target.startsWith("city:") && target.substring(5).equals(loc.getCity())) {
                        return true;
                    }
                    if (target.startsWith("province:") && target.substring(9).equals(loc.getProvince())) {
                        return true;
                    }
                    if (target.startsWith("country:") && target.substring(8).equals(loc.getCountry())) {
                        return true;
                    }
                    if (target.equals(loc.getCity()) || target.equals(loc.getProvince())) {
                        return true;
                    }
                }
                return false;
            }
            case EQ: {
                String target = condition.getValue();
                return target.equals(loc.getCity()) || target.equals(loc.getProvince()) || target.equals(loc.getCountry());
            }
            default:
                return false;
        }
    }
}
