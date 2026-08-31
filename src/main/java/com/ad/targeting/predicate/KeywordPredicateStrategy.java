package com.ad.targeting.predicate;

import com.ad.targeting.model.TargetingCondition;
import com.ad.targeting.model.UserProfile;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * 关键词定向策略
 *
 * 谓词定义：
 *   P_keyword(user) = |user.pageKeywords ∩ targetKeywords| ≥ 1
 *
 * 即用户页面内容中至少包含一个目标关键词
 */
@Component
public class KeywordPredicateStrategy implements DimensionPredicateStrategy {

    @Override
    public TargetingCondition.Dimension getDimension() {
        return TargetingCondition.Dimension.KEYWORD;
    }

    @Override
    public boolean test(UserProfile profile, TargetingCondition condition) {
        if (profile.getPageKeywords() == null || profile.getPageKeywords().isEmpty()) {
            return false;
        }

        String[] targetKeywords = condition.getValue().split(",");
        for (String target : targetKeywords) {
            target = target.trim().toLowerCase();
            for (String pageKeyword : profile.getPageKeywords()) {
                if (pageKeyword.toLowerCase().contains(target)) {
                    return true;
                }
            }
        }
        return false;
    }
}
