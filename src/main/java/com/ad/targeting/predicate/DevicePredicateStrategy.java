package com.ad.targeting.predicate;

import com.ad.targeting.model.TargetingCondition;
import com.ad.targeting.model.UserProfile;
import org.springframework.stereotype.Component;

/**
 * 设备类型定向策略
 *
 * 谓词定义：
 *   P_device(user) = (user.device ∈ targetDevices)
 *
 * 支持设备类型：MOBILE, TABLET, DESKTOP
 */
@Component
public class DevicePredicateStrategy implements DimensionPredicateStrategy {

    @Override
    public TargetingCondition.Dimension getDimension() {
        return TargetingCondition.Dimension.DEVICE;
    }

    @Override
    public boolean test(UserProfile profile, TargetingCondition condition) {
        if (profile.getDevice() == null) return false;
        return condition.evaluate(profile.getDevice());
    }
}
