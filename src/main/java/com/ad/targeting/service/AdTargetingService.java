package com.ad.targeting.service;

import com.ad.targeting.bidding.EcpmCalculator;
import com.ad.targeting.index.AdIndexManager;
import com.ad.targeting.kafka.BehaviorEventProducer;
import com.ad.targeting.model.*;
import com.ad.targeting.predicate.TruthTableEvaluator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * 广告定向核心服务
 *
 * ══════════════════════════════════════════════════════════════
 * 系统架构概览
 * ══════════════════════════════════════════════════════════════
 *
 *  target_ads() 完整执行流程（对应《Redis in Action》§7.3.3 代码清单 7-11）:
 *
 *  ┌──────────────────────────────────────────────────────────────┐
 *  │ Step 1: 位置匹配（Redis Set SUNIONSTORE）                      │
 *  │   → 输入: 用户的 locationTokens                                │
 *  │   → 输出: matchedByLocation (临时Set)                          │
 *  │   → 计算: 基础 eCPM (ZINTERSTORE with base weight)            │
 *  ├──────────────────────────────────────────────────────────────┤
 *  │ Step 2: 内容匹配（Redis Set SINTERSTORE + 同义词SUNIONSTORE）  │
 *  │   → 输入: 页面关键词 + 广告关键词                               │
 *  │   → 输出: matchedByContent (临时Set)                           │
 *  │   → 计算: 附加值 eCPM (MAX/MIN ZUNIONSTORE → avg)             │
 *  ├──────────────────────────────────────────────────────────────┤
 *  │ Step 3: 加权排序（Redis ZSet ZINTERSTORE WEIGHTS）             │
 *  │   → finalEcpm = α × baseEcpm + β × additionEcpm              │
 *  │   → 取 eCPM 最高的 N 个广告                                    │
 *  ├──────────────────────────────────────────────────────────────┤
 *  │ Step 4: 真值表判定（位运算谓词逻辑）                             │
 *  │   → 对候选集应用剩余维度条件（年龄、性别、设备等）               │
 *  │   → 生成真值表分析报告                                         │
 *  ├──────────────────────────────────────────────────────────────┤
 *  │ Step 5: 记录结果 + 发送 Kafka 事件                              │
 *  │   → record_targeting_result() → Kafka IMPRESSION event        │
 *  └──────────────────────────────────────────────────────────────┘
 *
 * ══════════════════════════════════════════════════════════════
 * 性能优化策略（先小规模交集，后大规模并集）
 * ══════════════════════════════════════════════════════════════
 *
 * 对应《Redis in Action》§7.3.3 中图 7-5 vs 图 7-6 的对比
 *
 * 策略 A（先并后交 - 较差）：
 *   1. SUNIONSTORE 所有单词附加值 → 大型ZSet
 *   2. SINTERSTORE 与位置匹配取交集
 *   → 需要处理所有单词ZSet的全部数据
 *
 * 策略 B（先交后并 - 本实现采用）：
 *   1. 先用位置限定缩小范围 → 小型候选集
 *   2. 对小型候选集逐词计算附加值
 *   3. ZUNIONSTORE 合并最终结果
 *   → 大幅减少Redis内存瞬时占用和响应耗时
 * ══════════════════════════════════════════════════════════════
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdTargetingService {

    private final AdIndexManager indexManager;
    private final EcpmCalculator ecpmCalculator;
    private final TruthTableEvaluator truthTableEvaluator;
    private final BehaviorEventProducer eventProducer;
    private final StringRedisTemplate redisTemplate;

    private final Map<String, Ad> adCache = new java.util.concurrent.ConcurrentHashMap<>();

    @Value("${ad-engine.targeting.max-explained-candidates:100}")
    private int maxExplainedCandidates;

    private static final int MAX_PIPELINE_LOG_ENTRIES = 40;

    public TargetingResponse targetAds(TargetingRequest request) {
        long startTime = System.currentTimeMillis();
        String requestId = request.getRequestId();
        UserProfile profile = request.getUserProfile();

        List<TargetingResponse.PipelineStage> stages = new ArrayList<>();
        List<TargetingResponse.CandidateEvaluation> evaluations = new ArrayList<>();

        log.info("═══════════════════════════════════════════════");
        log.info("[Targeting] 开始定向处理: requestId={}", requestId);
        log.info("[Targeting] 用户画像: location={}, age={}, gender={}, device={}, os={}",
                profile.getLocation().getCity(),
                profile.getAge(),
                profile.getGender(),
                profile.getDevice(),
                profile.getOs());

        StringBuilder pipelineLog = new StringBuilder();
        String targetId = "tgt:" + UUID.randomUUID().toString().substring(0, 8);

        long stageStart = System.nanoTime();
        pipelineLog.append("Step1: 位置匹配\n");
        List<String> locationTokens = profile.getLocation().toLocationTokens();
        String locationMatchKey = "tmp:loc:" + targetId;
        long locationCandidates = indexManager.matchLocation(locationTokens, locationMatchKey);
        pipelineLog.append(String.format("  位置Token: %s → %d 候选\n", locationTokens, locationCandidates));

        stages.add(buildStage("LOCATION_RECALL", "地域召回", adCache.size(),
                (int) locationCandidates, elapsedSince(stageStart),
                locationTokens.isEmpty() ? "未提供地域 Token" : String.join(" · ", locationTokens)));

        if (locationCandidates == 0) {
            log.warn("[Targeting] 位置匹配无结果");
            return buildEmptyResponse(requestId, targetId, pipelineLog.toString(), startTime,
                    stages, evaluations, 0);
        }

        stageStart = System.nanoTime();
        pipelineLog.append("Step2: 内容匹配\n");
        List<String> pageKeywords = profile.getPageKeywords() != null
                ? profile.getPageKeywords() : List.of();

        Set<String> indexedRequestKeywords = new LinkedHashSet<>();

        for (String keyword : pageKeywords) {
            String wordKey = "ad:idx:word:" + keyword.toLowerCase();
            Long size = redisTemplate.opsForSet().size(wordKey);
            if (size != null && size > 0) {
                indexedRequestKeywords.add(keyword);
                pipelineLog.append(String.format("  匹配关键词: '%s' (%d个广告)\n", keyword, size));
            }
        }

        stages.add(buildStage("CONTENT_MATCH", "内容匹配", (int) locationCandidates,
                (int) locationCandidates, elapsedSince(stageStart),
                indexedRequestKeywords.isEmpty()
                        ? "没有命中已建索引的页面关键词"
                        : "命中索引：" + String.join("、", indexedRequestKeywords)));

        stageStart = System.nanoTime();
        pipelineLog.append("Step3: eCPM计算\n");
        Set<String> candidateAds = redisTemplate.opsForSet().members(locationMatchKey);
        if (candidateAds == null || candidateAds.isEmpty()) {
            return buildEmptyResponse(requestId, targetId, pipelineLog.toString(), startTime,
                    stages, evaluations, 0);
        }

        Map<String, AdIndexManager.RuntimeStats> runtimeStats =
                indexManager.getRuntimeStats(candidateAds);
        PriorityQueue<TargetingResponse.MatchedAd> topQueue = new PriorityQueue<>(
                Comparator.comparingDouble(TargetingResponse.MatchedAd::getFinalEcpm));
        int predicateMatchedCount = 0;
        int processedCount = 0;

        for (String adId : candidateAds) {
            processedCount++;
            Ad ad = adCache.get(adId);
            if (ad == null || ad.getStatus() != Ad.AdStatus.ACTIVE) {
                continue;
            }

            TruthTableEvaluator.TargetingResult predicateResult =
                    truthTableEvaluator.evaluate(ad.getTargetingConditions(), profile);

            List<TargetingResponse.DimensionEvaluation> dimensions = null;
            if (evaluations.size() < maxExplainedCandidates) {
                dimensions = toDimensionEvaluations(predicateResult.dimensionResults());
                evaluations.add(TargetingResponse.CandidateEvaluation.builder()
                        .adId(adId)
                        .title(ad.getTitle())
                        .matched(predicateResult.matched())
                        .matchedMask(predicateResult.matchedMask())
                        .requiredMask(predicateResult.requiredMask())
                        .matchRate(predicateResult.getMatchRate())
                        .dimensions(dimensions)
                        .build());
            }

            if (!predicateResult.matched()) {
                if (processedCount <= MAX_PIPELINE_LOG_ENTRIES) {
                    pipelineLog.append(String.format("  广告 %s 谓词判定未通过\n", adId));
                }
                continue;
            }

            predicateMatchedCount++;

            if (processedCount <= MAX_PIPELINE_LOG_ENTRIES) {
                pipelineLog.append(String.format("  广告 %s 谓词判定通过\n", adId));
            }

            AdIndexManager.RuntimeStats stats = runtimeStats.getOrDefault(adId,
                    new AdIndexManager.RuntimeStats(0, 0, 0, 0));
            long views = stats.views();
            long clicks = stats.clicks();
            long actions = stats.actions();
            double baseEcpm = ecpmCalculator.calculateBaseEcpm(
                    ad.getBillingType(), ad.getBidPrice(), views, clicks, actions);

            List<String> adMatchedKeywords = matchKeywords(pageKeywords, ad.getKeywords());

            double additionValue = 0.0;
            if (!adMatchedKeywords.isEmpty()) {
                List<Double> wordValues = new ArrayList<>();
                for (String kw : adMatchedKeywords) {
                    double val = (stats.baseEcpm() > 0 ? stats.baseEcpm() : baseEcpm) * 0.1;
                    wordValues.add(val);
                }
                additionValue = ecpmCalculator.calculateAdditionValue(
                        wordValues.stream().mapToDouble(Double::doubleValue).toArray());
            }

            double finalEcpm = ecpmCalculator.calculateFinalEcpm(baseEcpm, additionValue);

            if (dimensions == null) {
                dimensions = toDimensionEvaluations(predicateResult.dimensionResults());
            }
            TargetingResponse.MatchedAd rankedAd = TargetingResponse.MatchedAd.builder()
                    .adId(adId)
                    .title(ad.getTitle())
                    .description(ad.getDescription())
                    .baseEcpm(baseEcpm)
                    .additionValue(additionValue)
                    .finalEcpm(finalEcpm)
                    .matchedKeywords(adMatchedKeywords)
                    .billingType(ad.getBillingType())
                    .landingUrl("https://example.com/ad/" + adId)
                    .matchedMask(predicateResult.matchedMask())
                    .requiredMask(predicateResult.requiredMask())
                    .matchRate(predicateResult.getMatchRate())
                    .dimensions(dimensions)
                    .build();

            topQueue.offer(rankedAd);
            if (topQueue.size() > request.getMaxAds()) {
                topQueue.poll();
            }

            if (processedCount <= MAX_PIPELINE_LOG_ENTRIES) {
                pipelineLog.append(String.format("  广告 %s: baseEcpm=%.2f, addition=%.2f, final=%.2f\n",
                        adId, baseEcpm, additionValue, finalEcpm));
            }
        }

        if (candidateAds.size() > MAX_PIPELINE_LOG_ENTRIES) {
            pipelineLog.append(String.format("  ... 已省略 %d 条候选日志\n",
                    candidateAds.size() - MAX_PIPELINE_LOG_ENTRIES));
        }

        stages.add(buildStage("PREDICATE_FILTER", "谓词过滤", candidateAds.size(),
                predicateMatchedCount, elapsedSince(stageStart), "按位掩码检查多维定向条件"));

        stageStart = System.nanoTime();
        List<TargetingResponse.MatchedAd> topAds = new ArrayList<>(topQueue);
        topAds.sort((a, b) -> Double.compare(b.getFinalEcpm(), a.getFinalEcpm()));


        stages.add(buildStage("ECPM_RANKING", "eCPM 竞价", predicateMatchedCount, topAds.size(),
                elapsedSince(stageStart), "按最终 eCPM 降序，返回 Top " + request.getMaxAds()));

        for (int rank = 0; rank < topAds.size(); rank++) {
            TargetingResponse.MatchedAd ad = topAds.get(rank);
            Ad originalAd = adCache.get(ad.getAdId());
            if (originalAd != null) {
                recordTargetingResult(targetId, ad.getAdId(), ad.getMatchedKeywords(), rank == 0);
                eventProducer.sendImpressionEvent(UserBehaviorEvent.builder()
                        .eventType(UserBehaviorEvent.EventType.IMPRESSION)
                        .adId(ad.getAdId())
                        .targetingId(targetId)
                        .userId(profile.getUserId())
                        .matchedKeywords(ad.getMatchedKeywords())
                        .timestamp(java.time.LocalDateTime.now())
                        .billingType(ad.getBillingType())
                        .bidPrice(originalAd.getBidPrice())
                        .build());
            }
        }

        long elapsed = System.currentTimeMillis() - startTime;
        log.info("[Targeting] 定向完成: {} candidates → {} results,耗时{}ms",
                candidateAds.size(), topAds.size(), elapsed);

        return TargetingResponse.builder()
                .requestId(requestId)
                .targetingId(targetId)
                .matchedAds(topAds)
                .totalCandidates(candidateAds.size())
                .elapsedTimeMs(elapsed)
                .filterPipelineLog(pipelineLog.toString())
                .pipelineStages(stages)
                .candidateEvaluations(evaluations)
                .candidateEvaluationsTotal(candidateAds.size())
                .candidateEvaluationsTruncated(evaluations.size() < candidateAds.size())
                .build();
    }

    /**
     * 记录定向结果
     *
     * 对应《Redis in Action》代码清单 7-14 record_targeting_result()
     *
     * 记录内容包括：
     * 1. 被定向的单词集合
     * 2. 广告展示计数
     * 3. 各单词展示计数
     */
    private void recordTargetingResult(String targetId, String adId, List<String> matchedKeywords,
                                       boolean primary) {
        indexManager.incrementViewCount(adId);

        String targetKey = "ad:target:" + targetId + ":" + adId;
        redisTemplate.opsForHash().put(targetKey, "adId", adId);
        redisTemplate.opsForHash().put(targetKey, "keywords", String.join(",", matchedKeywords));
        redisTemplate.expire(targetKey, 900, java.util.concurrent.TimeUnit.SECONDS);

        // Keep the old targetingId-only key for API compatibility; it points at rank #1.
        if (primary) {
            String legacyKey = "ad:target:" + targetId;
            redisTemplate.opsForHash().put(legacyKey, "adId", adId);
            redisTemplate.opsForHash().put(legacyKey, "keywords", String.join(",", matchedKeywords));
            redisTemplate.expire(legacyKey, 900, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    public void recordClick(String targetingId, String requestedAdId, boolean isAction) {
        String targetKey = requestedAdId == null || requestedAdId.isBlank()
                ? "ad:target:" + targetingId
                : "ad:target:" + targetingId + ":" + requestedAdId;
        Map<Object, Object> targetData = redisTemplate.opsForHash().entries(targetKey);

        if (targetData.isEmpty()) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND, "定向记录不存在或已过期");
        }

        String adId = (String) targetData.get("adId");
        String keywordsStr = (String) targetData.get("keywords");
        List<String> keywords = keywordsStr != null
                ? Arrays.asList(keywordsStr.split(",")) : List.of();
        if (isAction) {
            indexManager.incrementActionCount(adId);
        } else {
            indexManager.incrementClickCount(adId);
        }

        Ad ad = adCache.get(adId);
        UserBehaviorEvent event = UserBehaviorEvent.builder()
                .eventType(isAction ? UserBehaviorEvent.EventType.ACTION : UserBehaviorEvent.EventType.CLICK)
                .adId(adId)
                .targetingId(targetingId)
                .matchedKeywords(keywords)
                .timestamp(java.time.LocalDateTime.now())
                .isAction(isAction)
                .billingType(ad != null ? ad.getBillingType() : Ad.BillingType.CPC)
                .bidPrice(ad != null ? ad.getBidPrice() : 0.0)
                .build();
        if (isAction) {
            eventProducer.sendActionEvent(event);
        } else {
            eventProducer.sendClickEvent(event);
        }

        log.info("[Click] 广告 {} 被点击 (action={})", adId, isAction);
    }

    /**
     * 更新广告 eCPM（从行为学习数据反哺）
     *
     * 对应《Redis in Action》§7.3.4 的 update_cpm() 逻辑
     *
     * 算法流程：
     * 1. 获取广告当前的展示次数和点击次数
     * 2. 计算当前 CTR
     * 3. 重新计算基础 eCPM
     * 4. 更新 Redis ZSet 中的 eCPM 分值
     * 5. 对每个关键词更新附加值
     */
    public void updateEcpm(String adId) {
        Ad ad = adCache.get(adId);
        if (ad == null) {
            log.warn("[UpdateCPM] 广告不存在: {}", adId);
            return;
        }

        long views = indexManager.getViewCount(adId);
        long clicks = indexManager.getClickCount(adId);
        long actions = indexManager.getActionCount(adId);

        double baseEcpm = ecpmCalculator.calculateBaseEcpm(
                ad.getBillingType(), ad.getBidPrice(), views, clicks, actions);

        indexManager.updateBaseEcpm(adId, baseEcpm);

        log.info("[UpdateCPM] 广告 {} eCPM已更新: views={}, clicks={}, eCPM={}",
                adId, views, clicks, baseEcpm);
    }

    public void registerAd(Ad ad) {
        registerAds(List.of(ad));
    }

    public void registerAds(List<Ad> ads) {
        if (ads == null || ads.isEmpty()) return;
        final int pipelineBatchSize = 2_000;
        List<AdIndexManager.BulkAdIndexEntry> entries = new ArrayList<>(
                Math.min(ads.size(), pipelineBatchSize));
        for (Ad ad : ads) {
            adCache.put(ad.getAdId(), ad);
            List<String> formattedLocations = (ad.getLocations() == null ? List.<String>of() : ad.getLocations())
                    .stream().map(loc -> loc.contains(":") ? loc : "city:" + loc).toList();
            List<String> keywords = ad.getKeywords() != null ? ad.getKeywords() : List.of();
            double initialEcpm = ecpmCalculator.calculateBaseEcpm(
                    ad.getBillingType(), ad.getBidPrice(), 0, 0, 0);
            Map<String, String> metadata = new HashMap<>();
            metadata.put("adId", ad.getAdId());
            metadata.put("title", ad.getTitle());
            metadata.put("description", ad.getDescription());
            metadata.put("billingType", ad.getBillingType().name());
            metadata.put("bidPrice", String.valueOf(ad.getBidPrice()));
            metadata.put("budget", String.valueOf(ad.getBudget()));
            metadata.put("keywords", String.join(",", keywords));
            metadata.put("locations", String.join(",", formattedLocations));
            entries.add(new AdIndexManager.BulkAdIndexEntry(
                    ad.getAdId(), formattedLocations, keywords, initialEcpm, metadata));
            if (entries.size() == pipelineBatchSize) {
                indexManager.bulkIndexAds(entries);
                entries.clear();
            }
        }
        if (!entries.isEmpty()) indexManager.bulkIndexAds(entries);
        log.info("[Register] 批量广告注册完成: {} ads, cacheSize={}", ads.size(), adCache.size());
    }

    public List<Map<String, Object>> getAdOverviews() {
        return getAdOverviews(0, 100);
    }

    public List<Map<String, Object>> getAdOverviews(int offset, int limit) {
        List<Ad> page = adCache.values().stream()
                .sorted(Comparator.comparing(Ad::getAdId))
                .skip(Math.max(0, offset))
                .limit(Math.max(1, Math.min(limit, 500)))
                .toList();
        Map<String, AdIndexManager.RuntimeStats> stats = indexManager.getRuntimeStats(
                page.stream().map(Ad::getAdId).toList());
        return page.stream().map(ad -> buildAdOverview(ad, stats.get(ad.getAdId()))).toList();
    }

    public Map<String, Object> getDashboardSummary() {
        long views = (long) indexManager.getScoreTotal("ad:stats:viewed");
        long clicks = (long) indexManager.getScoreTotal("ad:stats:clicked");
        long actions = (long) indexManager.getScoreTotal("ad:stats:actioned");
        long activeAds = adCache.values().stream().filter(ad -> ad.getStatus() == Ad.AdStatus.ACTIVE).count();

        List<String> topIds = indexManager.getTopBaseEcpm(8).stream().map(Map.Entry::getKey).toList();
        Map<String, AdIndexManager.RuntimeStats> topStats = indexManager.getRuntimeStats(topIds);
        List<Map<String, Object>> topAds = topIds.stream().map(adCache::get).filter(Objects::nonNull)
                .map(ad -> buildAdOverview(ad, topStats.get(ad.getAdId()))).toList();
        Map<String, Long> billingDistribution = adCache.values().stream()
                .collect(Collectors.groupingBy(ad -> ad.getBillingType().name(), Collectors.counting()));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalAds", adCache.size());
        summary.put("activeAds", activeAds);
        summary.put("views", views);
        summary.put("clicks", clicks);
        summary.put("actions", actions);
        summary.put("ctr", views == 0 ? 0.0 : (double) clicks / views);
        summary.put("conversionRate", clicks == 0 ? 0.0 : (double) actions / clicks);
        summary.put("ads", topAds);
        summary.put("billingDistribution", billingDistribution);
        return summary;
    }

    private Map<String, Object> buildAdOverview(Ad ad, AdIndexManager.RuntimeStats stats) {
        AdIndexManager.RuntimeStats safe = stats != null ? stats : new AdIndexManager.RuntimeStats(0, 0, 0, 0);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("adId", ad.getAdId());
        row.put("title", ad.getTitle());
        row.put("advertiser", ad.getAdvertiser());
        row.put("billingType", ad.getBillingType());
        row.put("bidPrice", ad.getBidPrice());
        row.put("budget", ad.getBudget());
        row.put("status", ad.getStatus());
        row.put("keywords", ad.getKeywords());
        row.put("locations", ad.getLocations());
        row.put("views", safe.views());
        row.put("clicks", safe.clicks());
        row.put("actions", safe.actions());
        row.put("ctr", safe.views() == 0 ? 0.0 : (double) safe.clicks() / safe.views());
        row.put("conversionRate", safe.clicks() == 0 ? 0.0 : (double) safe.actions() / safe.clicks());
        row.put("baseEcpm", safe.baseEcpm());
        return row;
    }

    private List<String> matchKeywords(List<String> pageKeywords, List<String> adKeywords) {
        if (pageKeywords == null || adKeywords == null) return List.of();
        Set<String> normalizedAdKeywords = adKeywords.stream()
                .filter(Objects::nonNull)
                .map(word -> word.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        return pageKeywords.stream()
                .filter(Objects::nonNull)
                .filter(word -> normalizedAdKeywords.contains(word.toLowerCase(Locale.ROOT)))
                .distinct()
                .collect(Collectors.toList());
    }

    private List<TargetingResponse.DimensionEvaluation> toDimensionEvaluations(
            List<TruthTableEvaluator.DimensionResult> results) {
        return results.stream().map(result -> {
            TargetingCondition condition = result.condition();
            String expected = condition.getValueTo() == null
                    ? condition.getValue()
                    : condition.getValue() + " ~ " + condition.getValueTo();
            return TargetingResponse.DimensionEvaluation.builder()
                    .dimension(result.dimension().name())
                    .label(result.dimension().getDescription())
                    .matched(result.matched())
                    .operator(condition.getOperator().name())
                    .expectedValue(expected)
                    .description(result.description())
                    .build();
        }).collect(Collectors.toList());
    }

    private TargetingResponse.PipelineStage buildStage(String key, String label, int input,
                                                        int output, long elapsed, String detail) {
        return TargetingResponse.PipelineStage.builder()
                .key(key)
                .label(label)
                .inputCount(input)
                .outputCount(output)
                .elapsedTimeMs(elapsed)
                .detail(detail)
                .build();
    }

    private long elapsedSince(long startedAtNanos) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos);
    }

    private TargetingResponse buildEmptyResponse(String requestId, String targetId,
                                                   String log, long startTime,
                                                   List<TargetingResponse.PipelineStage> stages,
                                                   List<TargetingResponse.CandidateEvaluation> evaluations,
                                                   int totalCandidates) {
        return TargetingResponse.builder()
                .requestId(requestId)
                .targetingId(targetId)
                .matchedAds(List.of())
                .totalCandidates(totalCandidates)
                .elapsedTimeMs(System.currentTimeMillis() - startTime)
                .filterPipelineLog(log)
                .pipelineStages(stages)
                .candidateEvaluations(evaluations)
                .candidateEvaluationsTotal(totalCandidates)
                .candidateEvaluationsTruncated(false)
                .build();
    }
}
