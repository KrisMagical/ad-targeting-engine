package com.ad.targeting.runner;

import com.ad.targeting.model.Ad;
import com.ad.targeting.model.TargetingCondition;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Deterministic, repeatable dataset generator for local scale testing. */
@Component
public class SyntheticAdGenerator {

    private static final String[][] LOCATIONS = {
            {"北京", "北京"}, {"上海", "上海"}, {"广州", "广东"}, {"深圳", "广东"},
            {"杭州", "浙江"}, {"成都", "四川"}, {"武汉", "湖北"}, {"南京", "江苏"},
            {"西安", "陕西"}, {"重庆", "重庆"}
    };

    private static final Category[] CATEGORIES = {
            new Category("智能终端", "科技品牌", List.of("科技", "手机", "数码", "旗舰")),
            new Category("品质购物季", "零售平台", List.of("购物", "优惠", "折扣", "满减")),
            new Category("工程师课程", "在线教育", List.of("编程", "教育", "课程", "学习")),
            new Category("高端生活方式", "精品消费", List.of("高端", "品质", "腕表", "奢侈")),
            new Category("城市出行计划", "出行服务", List.of("汽车", "出行", "新能源", "城市")),
            new Category("健康管理方案", "健康科技", List.of("健康", "运动", "智能", "生活")),
            new Category("旅行灵感目的地", "旅行平台", List.of("旅行", "酒店", "度假", "攻略")),
            new Category("企业增长云服务", "企业软件", List.of("企业", "云服务", "效率", "数据"))
    };

    public List<Ad> generate(int startId, int count) {
        List<Ad> ads = new ArrayList<>(Math.max(0, count));
        LocalDateTime now = LocalDateTime.now();
        for (int offset = 0; offset < count; offset++) {
            int sequence = startId + offset;
            Category category = CATEGORIES[sequence % CATEGORIES.length];
            String[] location = LOCATIONS[sequence % LOCATIONS.length];
            Ad.BillingType billingType = Ad.BillingType.values()[sequence % 3];
            double bidPrice = switch (billingType) {
                case CPM -> 2.0 + (sequence % 240) / 10.0;
                case CPC -> 0.15 + (sequence % 100) / 100.0;
                case CPA -> 8.0 + (sequence % 400) / 10.0;
            };
            int minAge = 18 + sequence % 13;
            int maxAge = Math.min(65, minAge + 20 + sequence % 10);

            ads.add(Ad.builder()
                    .adId(String.format("ad:%06d", sequence))
                    .title(category.title() + " · " + String.format("%04d", sequence))
                    .description("面向" + location[0] + "用户的规模化广告实验素材")
                    .advertiser(category.advertiser() + " " + (sequence % 120 + 1))
                    .billingType(billingType)
                    .bidPrice(bidPrice)
                    .budget(5_000 + (sequence % 500) * 100.0)
                    .locations(List.of("city:" + location[0], "province:" + location[1], "country:中国"))
                    .keywords(category.keywords())
                    .targetingConditions(List.of(
                            TargetingCondition.builder()
                                    .dimension(TargetingCondition.Dimension.LOCATION)
                                    .operator(TargetingCondition.Operator.IN)
                                    .value("city:" + location[0] + ",province:" + location[1] + ",country:中国")
                                    .logicalOp(TargetingCondition.LogicalOp.AND)
                                    .build(),
                            TargetingCondition.builder()
                                    .dimension(TargetingCondition.Dimension.AGE)
                                    .operator(TargetingCondition.Operator.BTW)
                                    .value(String.valueOf(minAge))
                                    .valueTo(String.valueOf(maxAge))
                                    .logicalOp(TargetingCondition.LogicalOp.AND)
                                    .build(),
                            TargetingCondition.builder()
                                    .dimension(TargetingCondition.Dimension.DEVICE)
                                    .operator(TargetingCondition.Operator.IN)
                                    .value(sequence % 4 == 0 ? "DESKTOP,TABLET" : "MOBILE,TABLET")
                                    .build()
                    ))
                    .status(sequence % 100 == 0 ? Ad.AdStatus.PAUSED : Ad.AdStatus.ACTIVE)
                    .createdAt(now.minusDays(sequence % 30))
                    .expireAt(now.plusDays(30 + sequence % 90))
                    .build());
        }
        return ads;
    }

    private record Category(String title, String advertiser, List<String> keywords) {}
}
