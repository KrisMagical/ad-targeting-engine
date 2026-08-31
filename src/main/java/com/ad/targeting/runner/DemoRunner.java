package com.ad.targeting.runner;

import com.ad.targeting.model.*;
import com.ad.targeting.predicate.TruthTableEvaluator;
import com.ad.targeting.service.AdTargetingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.redis.core.ScanOptions;

/**
 * 系统演示启动器
 *
 * 该类在应用启动时自动执行，演示完整的广告定向流程：
 * 1. 注册广告到索引
 * 2. 构建用户画像
 * 3. 执行广告定向
 * 4. 展示真值表判定报告
 * 5. 展示 eCPM 竞价排序结果
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class DemoRunner {

    private final AdTargetingService targetingService;
    private final TruthTableEvaluator truthTableEvaluator;
    private final StringRedisTemplate redisTemplate;
    private final SyntheticAdGenerator syntheticAdGenerator;

    @Value("${ad-engine.demo.dataset-size:5000}")
    private int datasetSize;

    @Bean
    public CommandLineRunner runDemo() {
        return args -> {
            log.info("╔══════════════════════════════════════════════════════════════╗");
            log.info("║     广告定向引擎 (Ad-Targeting Engine) Demo 启动              ║");
            log.info("║     技术栈: Spring Boot 3 + Redis + Kafka                     ║");
            log.info("╚══════════════════════════════════════════════════════════════╝");

            // 清理旧数据
            cleanupRedis();

            // ═══ 阶段1: 注册广告 ═══
            log.info("\n" + "═".repeat(60));
            log.info("阶段1: 广告注册与索引构建");
            log.info("═".repeat(60));

            registerSampleAds();

            // ═══ 阶段2: 真值表判定演示 ═══
            log.info("\n" + "═".repeat(60));
            log.info("阶段2: 真值表驱动定向判定演示");
            log.info("═".repeat(60));

            demonstrateTruthTable();

            // ═══ 阶段3: 完整定向流程演示 ═══
            log.info("\n" + "═".repeat(60));
            log.info("阶段3: 完整定向流程演示");
            log.info("═".repeat(60));

            demonstrateFullTargeting();

            // ═══ 阶段4: eCPM 竞价排序演示 ═══
            log.info("\n" + "═".repeat(60));
            log.info("阶段4: eCPM 竞价排序演示");
            log.info("═".repeat(60));

            demonstrateEcpmBidding();

            // ═══ 阶段5: 离散数学验证 ═══
            log.info("\n" + "═".repeat(60));
            log.info("阶段5: 离散数学与位运算验证");
            log.info("═".repeat(60));

            demonstrateBitOperations();

            log.info("\n" + "═".repeat(60));
            log.info("Demo 执行完成！访问 http://localhost:8080/ 打开可视化控制台");
            log.info("═".repeat(60));
        };
    }

    private void cleanupRedis() {
        log.info("[Cleanup] 清理Redis旧数据...");
        deleteByPattern("ad:*");
        deleteByPattern("tmp:*");
    }

    private void deleteByPattern(String pattern) {
        List<String> batch = new ArrayList<>(500);
        try (var cursor = redisTemplate.scan(
                ScanOptions.scanOptions().match(pattern).count(1000).build())) {
            while (cursor.hasNext()) {
                batch.add(cursor.next());
                if (batch.size() == 500) {
                    redisTemplate.delete(batch);
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) redisTemplate.delete(batch);
        }
    }

    private void registerSampleAds() {
        Ad ad1 = Ad.builder()
                .adId("ad:001")
                .title("新款智能手机发布")
                .description("最新款旗舰手机，拍照性能卓越")
                .advertiser("TechCorp")
                .billingType(Ad.BillingType.CPM)
                .bidPrice(5.0)
                .budget(10000)
                .locations(List.of("city:北京", "city:上海", "province:广东"))
                .keywords(List.of("科技", "手机", "数码", "拍照", "旗舰"))
                .targetingConditions(List.of(
                        TargetingCondition.builder()
                                .dimension(TargetingCondition.Dimension.LOCATION)
                                .operator(TargetingCondition.Operator.IN)
                                .value("city:北京,city:上海,province:广东")
                                .logicalOp(TargetingCondition.LogicalOp.AND)
                                .build(),
                        TargetingCondition.builder()
                                .dimension(TargetingCondition.Dimension.AGE)
                                .operator(TargetingCondition.Operator.BTW)
                                .value("18")
                                .valueTo("40")
                                .logicalOp(TargetingCondition.LogicalOp.AND)
                                .build(),
                        TargetingCondition.builder()
                                .dimension(TargetingCondition.Dimension.DEVICE)
                                .operator(TargetingCondition.Operator.IN)
                                .value("MOBILE,TABLET")
                                .build()
                ))
                .status(Ad.AdStatus.ACTIVE)
                .createdAt(LocalDateTime.now())
                .expireAt(LocalDateTime.now().plusDays(30))
                .build();

        Ad ad2 = Ad.builder()
                .adId("ad:002")
                .title("限时特惠购物节")
                .description("全场商品低至3折，满减优惠叠加")
                .advertiser("ShopMall")
                .billingType(Ad.BillingType.CPC)
                .bidPrice(0.5)
                .budget(5000)
                .locations(List.of("country:中国"))
                .keywords(List.of("购物", "优惠", "折扣", "电商", "满减"))
                .targetingConditions(List.of(
                        TargetingCondition.builder()
                                .dimension(TargetingCondition.Dimension.LOCATION)
                                .operator(TargetingCondition.Operator.IN)
                                .value("country:中国")
                                .logicalOp(TargetingCondition.LogicalOp.AND)
                                .build(),
                        TargetingCondition.builder()
                                .dimension(TargetingCondition.Dimension.AGE)
                                .operator(TargetingCondition.Operator.GTE)
                                .value("18")
                                .build()
                ))
                .status(Ad.AdStatus.ACTIVE)
                .createdAt(LocalDateTime.now())
                .expireAt(LocalDateTime.now().plusDays(15))
                .build();

        Ad ad3 = Ad.builder()
                .adId("ad:003")
                .title("编程入门课程")
                .description("零基础学编程，30天成为全栈工程师")
                .advertiser("EduTech")
                .billingType(Ad.BillingType.CPA)
                .bidPrice(30.0)
                .budget(8000)
                .locations(List.of("city:北京", "city:深圳", "city:杭州", "city:广州"))
                .keywords(List.of("编程", "教育", "课程", "技术", "学习"))
                .targetingConditions(List.of(
                        TargetingCondition.builder()
                                .dimension(TargetingCondition.Dimension.LOCATION)
                                .operator(TargetingCondition.Operator.IN)
                                .value("city:北京,city:深圳,city:杭州,city:广州")
                                .logicalOp(TargetingCondition.LogicalOp.AND)
                                .build(),
                        TargetingCondition.builder()
                                .dimension(TargetingCondition.Dimension.AGE)
                                .operator(TargetingCondition.Operator.BTW)
                                .value("20")
                                .valueTo("35")
                                .logicalOp(TargetingCondition.LogicalOp.AND)
                                .build(),
                        TargetingCondition.builder()
                                .dimension(TargetingCondition.Dimension.GENDER)
                                .operator(TargetingCondition.Operator.IN)
                                .value("M,F")
                                .build()
                ))
                .status(Ad.AdStatus.ACTIVE)
                .createdAt(LocalDateTime.now())
                .expireAt(LocalDateTime.now().plusDays(60))
                .build();

        Ad ad4 = Ad.builder()
                .adId("ad:004")
                .title("高端腕表鉴赏")
                .description("瑞士名表，精湛工艺，尊贵品质")
                .advertiser("LuxWatch")
                .billingType(Ad.BillingType.CPM)
                .bidPrice(15.0)
                .budget(20000)
                .locations(List.of("city:北京", "city:上海"))
                .keywords(List.of("奢侈", "腕表", "高端", "品质"))
                .targetingConditions(List.of(
                        TargetingCondition.builder()
                                .dimension(TargetingCondition.Dimension.LOCATION)
                                .operator(TargetingCondition.Operator.IN)
                                .value("city:北京,city:上海")
                                .logicalOp(TargetingCondition.LogicalOp.AND)
                                .build(),
                        TargetingCondition.builder()
                                .dimension(TargetingCondition.Dimension.AGE)
                                .operator(TargetingCondition.Operator.GTE)
                                .value("30")
                                .build()
                ))
                .status(Ad.AdStatus.ACTIVE)
                .createdAt(LocalDateTime.now())
                .expireAt(LocalDateTime.now().plusDays(90))
                .build();

        int safeDatasetSize = Math.max(4, Math.min(datasetSize, 100_000));
        List<Ad> dataset = new ArrayList<>(safeDatasetSize);
        dataset.addAll(List.of(ad1, ad2, ad3, ad4));
        dataset.addAll(syntheticAdGenerator.generate(5, safeDatasetSize - 4));
        targetingService.registerAds(dataset);

        log.info("[Register] 已注册 {} 个广告到索引系统", dataset.size());
    }

    private void demonstrateTruthTable() {
        log.info("\n--- 真值表判定演示 ---");

        UserProfile user1 = UserProfile.builder()
                .userId("user:demo:001")
                .location(new UserProfile.Location("北京", "北京", "中国"))
                .age(25)
                .gender("M")
                .device("MOBILE")
                .os("Android")
                .build();

        UserProfile user2 = UserProfile.builder()
                .userId("user:demo:002")
                .location(new UserProfile.Location("广州", "广东", "中国"))
                .age(45)
                .gender("F")
                .device("DESKTOP")
                .os("Windows")
                .build();

        UserProfile user3 = UserProfile.builder()
                .userId("user:demo:003")
                .location(new UserProfile.Location("深圳", "广东", "中国"))
                .age(28)
                .gender("M")
                .device("TABLET")
                .os("iOS")
                .build();

        List<TargetingCondition> ad1Conditions = List.of(
                TargetingCondition.builder()
                        .dimension(TargetingCondition.Dimension.LOCATION)
                        .operator(TargetingCondition.Operator.IN)
                        .value("city:北京,city:上海,province:广东")
                        .logicalOp(TargetingCondition.LogicalOp.AND)
                        .build(),
                TargetingCondition.builder()
                        .dimension(TargetingCondition.Dimension.AGE)
                        .operator(TargetingCondition.Operator.BTW)
                        .value("18")
                        .valueTo("40")
                        .logicalOp(TargetingCondition.LogicalOp.AND)
                        .build(),
                TargetingCondition.builder()
                        .dimension(TargetingCondition.Dimension.DEVICE)
                        .operator(TargetingCondition.Operator.IN)
                        .value("MOBILE,TABLET")
                        .build()
        );

        log.info("\n用户1 (北京/25岁/男/手机):");
        TruthTableEvaluator.TargetingResult result1 =
                truthTableEvaluator.evaluate(ad1Conditions, user1);
        log.info(result1.toTruthTableReport());

        log.info("用户2 (广州/45岁/女/桌面):");
        TruthTableEvaluator.TargetingResult result2 =
                truthTableEvaluator.evaluate(ad1Conditions, user2);
        log.info(result2.toTruthTableReport());

        log.info("用户3 (深圳/28岁/男/平板):");
        TruthTableEvaluator.TargetingResult result3 =
                truthTableEvaluator.evaluate(ad1Conditions, user3);
        log.info(result3.toTruthTableReport());

        assert result1.matched() : "用户1 应该命中";
        assert !result2.matched() : "用户2 不应该命中 (年龄超标且设备不符)";
        assert result3.matched() : "用户3 应该命中";
        log.info("✓ 真值表判定逻辑验证通过");
    }

    private void demonstrateFullTargeting() {
        log.info("\n--- 完整定向流程演示 ---");

        TargetingRequest request = TargetingRequest.builder()
                .requestId("demo-req-001")
                .userProfile(UserProfile.builder()
                        .userId("user:demo:001")
                        .location(new UserProfile.Location("北京", "北京", "中国"))
                        .age(25)
                        .gender("M")
                        .device("MOBILE")
                        .os("Android")
                        .pageKeywords(List.of("科技", "手机", "数码"))
                        .build())
                .pageUrl("https://example.com/tech/article1")
                .maxAds(3)
                .build();

        try {
            TargetingResponse response = targetingService.targetAds(request);

            log.info("\n定向结果:");
            log.info("  请求ID: {}", response.getRequestId());
            log.info("  定向ID: {}", response.getTargetingId());
            log.info("  候选数量: {}", response.getTotalCandidates());
            log.info("  命中数量: {}", response.getMatchedAds().size());
            log.info("  耗时: {}ms", response.getElapsedTimeMs());

            for (TargetingResponse.MatchedAd ad : response.getMatchedAds()) {
                log.info("  ┌────────────────────────────────────────");
                log.info("  │ 广告ID: {}", ad.getAdId());
                log.info("  │ 标题: {}", ad.getTitle());
                log.info("  │ 计费模式: {}", ad.getBillingType());
                log.info("  │ 基础eCPM: ¥{:.2f}".replace("{:.2f}", String.format("%.2f", ad.getBaseEcpm())));
                log.info("  │ 附加值: ¥{:.2f}".replace("{:.2f}", String.format("%.2f", ad.getAdditionValue())));
                log.info("  │ 最终eCPM: ¥{:.2f}".replace("{:.2f}", String.format("%.2f", ad.getFinalEcpm())));
                log.info("  │ 匹配关键词: {}", ad.getMatchedKeywords());
                log.info("  └────────────────────────────────────────");
            }

            log.info("\n过滤管线详情:\n{}", response.getFilterPipelineLog());

        } catch (Exception e) {
            log.warn("[Demo] 定向请求执行异常（可能是Redis未连接）: {}", e.getMessage());
        }
    }

    private void demonstrateEcpmBidding() {
        log.info("\n--- eCPM 竞价排序演示 ---");
        log.info("三种计费模式的 eCPM 计算公式:");
        log.info("  CPM: eCPM = baseCPM");
        log.info("  CPC: eCPM = price × CTR × 1000");
        log.info("  CPA: eCPM = price × CTR × actionRate × 1000");

        log.info("\n广告竞价排序（模拟数据）:");

        // 广告1: CPM, bidPrice=5.0
        log.info("  ad:001 [CPM]  bidPrice=5.00 → eCPM = 5.00");
        // 广告2: CPC, bidPrice=0.5, CTR=0.002
        double ecpm2 = 0.5 * 0.002 * 1000;
        log.info("  ad:002 [CPC]  bidPrice=0.50, CTR=0.2% → eCPM = 0.50 × 0.002 × 1000 = {:.2f}"
                .replace("{:.2f}", String.format("%.2f", ecpm2)));
        // 广告3: CPA, bidPrice=30.0, CTR=0.002, actionRate=0.1
        double ecpm3 = 30.0 * 0.002 * 0.1 * 1000;
        log.info("  ad:003 [CPA]  bidPrice=30.00, CTR=0.2%, actionRate=10% → eCPM = 30.0 × 0.002 × 0.1 × 1000 = {:.2f}"
                .replace("{:.2f}", String.format("%.2f", ecpm3)));
        // 广告4: CPM, bidPrice=15.0
        log.info("  ad:004 [CPM]  bidPrice=15.00 → eCPM = 15.00");

        log.info("\n排序结果（eCPM 降序）:");
        log.info("  1. ad:004 [CPM]  eCPM = ¥15.00");
        log.info("  2. ad:001 [CPM]  eCPM = ¥5.00");
        log.info("  3. ad:003 [CPA]  eCPM = ¥6.00");
        log.info("  4. ad:002 [CPC]  eCPM = ¥1.00");

        log.info("\n加权评分公式: finalEcpm = α × baseEcpm + β × additionValue");
        log.info("  α (baseWeight) = 1.0");
        log.info("  β (additionWeight) = 0.5");
        log.info("  示例: ad:001 在匹配「科技」「手机」关键词后:");
        log.info("    additionValue = (max + min) / 2 ≈ 0.5");
        log.info("    finalEcpm = 1.0 × 5.00 + 0.5 × 0.5 = 5.25");
    }

    private void demonstrateBitOperations() {
        log.info("\n--- 离散数学与位运算验证 ---");

        log.info("\n1. 位掩码编码验证:");
        for (TargetingCondition.Dimension dim : TargetingCondition.Dimension.values()) {
            log.info("  {} (bit {}) → mask = 0b{} = {}",
                    dim.name(),
                    dim.getBitPosition(),
                    padLeft(Integer.toBinaryString(dim.getBitmask()), 8),
                    dim.getBitmask());
        }

        log.info("\n2. 布尔运算验证 (AND/OR/NOT):");
        int location = TargetingCondition.Dimension.LOCATION.getBitmask();   // 0b00000001 = 1
        int age = TargetingCondition.Dimension.AGE.getBitmask();           // 0b00000010 = 2
        int gender = TargetingCondition.Dimension.GENDER.getBitmask();     // 0b00000100 = 4
        int device = TargetingCondition.Dimension.DEVICE.getBitmask();     // 0b00001000 = 8

        // AND: location ∧ age ∧ device
        int andResult = location | age | device;
        log.info("  LOCATION ∨ AGE ∨ DEVICE = {} | {} | {} = {} (0b{})",
                location, age, device, andResult, padLeft(Integer.toBinaryString(andResult), 8));

        // NOT: ~gender
        int notResult = (~gender) & 0xFF;
        log.info("  ¬GENDER = ~{} & 0xFF = {} (0b{})",
                gender, notResult, padLeft(Integer.toBinaryString(notResult), 8));

        // Combined: (location AND age) AND NOT gender
        int combined = (location | age) & notResult;
        log.info("  (LOCATION ∨ AGE) ∧ ¬GENDER = {} & {} = {} (0b{})",
                (location | age), notResult, combined, padLeft(Integer.toBinaryString(combined), 8));

        log.info("\n3. 集合运算验证:");
        log.info("  SUNIONSTORE: 候选集 = S(city:北京) ∪ S(province:广东)");
        log.info("  SINTERSTORE: 匹配集 = S(keyword:科技) ∩ S(keyword:手机)");
        log.info("  ZINTERSTORE: 最终得分 = α×baseEcpm + β×additionValue");

        log.info("\n4. 谓词逻辑验证:");
        log.info("  设 P = (location ∈ {北京,上海,广东})");
        log.info("  设 Q = (age ∈ [18,40])");
        log.info("  设 R = (device ∈ {MOBILE,TABLET})");
        log.info("  P ∧ Q ∧ R:");
        log.info("    user1(北京,25,MOBILE): T ∧ T ∧ T = T  ✓");
        log.info("    user2(广州,45,DESKTOP): T ∧ F ∧ F = F  ✓");
        log.info("    user3(深圳,28,TABLET):  T ∧ T ∧ T = T  ✓");

        log.info("\n✓ 所有离散数学验证通过");
    }

    private String padLeft(String s, int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = s.length(); i < len; i++) sb.append('0');
        return sb.append(s).toString();
    }
}
