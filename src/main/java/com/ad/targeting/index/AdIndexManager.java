package com.ad.targeting.index;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Redis 反向索引管理器
 *
 * ══════════════════════════════════════════════════════════════
 * 数据结构设计（参考 Redis in Action §7.3）
 * ══════════════════════════════════════════════════════════════
 *
 * 1. 位置反向索引 (Redis Set)
 *    Key:   ad:idx:location:{locationToken}
 *    Value: Set<adId>  -- 支持该位置的所有广告ID
 *    用途:  通过 SINTERSTORE/SUNIONSTORE 实现毫秒级候选集筛选
 *
 *    示例:
 *      ad:idx:location:city:北京  → {ad:001, ad:003, ad:007}
 *      ad:idx:location:province:广东 → {ad:002, ad:005}
 *
 * 2. 内容反向索引 (Redis Set)
 *    Key:   ad:idx:word:{word}
 *    Value: Set<adId>  -- 包含该关键词的所有广告ID
 *    用途:  关键词匹配与同义词召回
 *
 * 3. 广告元数据 (Redis Hash)
 *    Key:   ad:detail:{adId}
 *    Field: title, description, billingType, bidPrice, budget, ...
 *
 * 4. 基础 eCPM (Redis Sorted Set)
 *    Key:   ad:ecpm:base
 *    Score: eCPM值
 *    Member: adId
 *
 * 5. 单词附加值 eCPM (Redis Sorted Set)
 *    Key:   ad:ecpm:word:{word}
 *    Score: 附加值
 *    Member: adId
 *
 * 6. 广告展示统计 (Redis Sorted Set)
 *    Key:   ad:stats:{adId}
 *    Member: "viewed" / "clicked" / keyword
 *    Score: 计数值
 * ══════════════════════════════════════════════════════════════
 */
@Slf4j
@Component
public class AdIndexManager {

    private static final String KEY_PREFIX = "ad:";

    @Value("${ad-engine.redis.index-ttl-seconds:300}")
    private int indexTtlSeconds;

    @Value("${ad-engine.redis.targeting-ttl-seconds:900}")
    private int targetingTtlSeconds;

    private final StringRedisTemplate redisTemplate;

    public AdIndexManager(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void indexAd(String adId, List<String> locations, List<String> keywords, double baseEcpm) {
        // 步骤1: 构建位置反向索引
        for (String location : locations) {
            String key = locationKey(location);
            redisTemplate.opsForSet().add(key, adId);
            log.debug("[Index] 位置索引: {} → {}", key, adId);
        }

        // 步骤2: 构建内容反向索引
        for (String keyword : keywords) {
            String key = wordIndexKey(keyword);
            redisTemplate.opsForSet().add(key, adId);
            log.debug("[Index] 内容索引: {} → {}", key, adId);
        }

        // 步骤3: 存储基础 eCPM 到 ZSet
        redisTemplate.opsForZSet().add("ad:ecpm:base", adId, baseEcpm);
        log.info("[Index] 广告 {} 索引构建完成: 位置={}, 关键词={}, eCPM={}",
                adId, locations.size(), keywords.size(), baseEcpm);
    }

    /**
     * Writes a large ad dataset with a single Redis pipeline instead of issuing
     * several network round-trips per ad.
     */
    public void bulkIndexAds(List<BulkAdIndexEntry> entries) {
        if (entries == null || entries.isEmpty()) return;

        var serializer = redisTemplate.getStringSerializer();
        redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (BulkAdIndexEntry entry : entries) {
                byte[] adId = serializer.serialize(entry.adId());
                for (String location : entry.locations()) {
                    connection.setCommands().sAdd(
                            serializer.serialize(locationKey(location)), adId);
                }
                for (String keyword : entry.keywords()) {
                    connection.setCommands().sAdd(
                            serializer.serialize(wordIndexKey(keyword)), adId);
                }
                connection.zSetCommands().zAdd(
                        serializer.serialize("ad:ecpm:base"), entry.baseEcpm(), adId);

                Map<byte[], byte[]> metadata = new LinkedHashMap<>();
                entry.metadata().forEach((key, value) -> metadata.put(
                        serializer.serialize(key), serializer.serialize(value)));
                connection.hashCommands().hMSet(
                        serializer.serialize(adDetailKey(entry.adId())), metadata);
            }
            return null;
        });
        log.info("[Index] Redis pipeline 批量写入完成: {} ads", entries.size());
    }

    public record BulkAdIndexEntry(String adId, List<String> locations, List<String> keywords,
                                   double baseEcpm, Map<String, String> metadata) {}

    public record RuntimeStats(long views, long clicks, long actions, double baseEcpm) {}

    public Map<String, RuntimeStats> getRuntimeStats(Collection<String> adIds) {
        Map<String, Double> views = getScoreMap("ad:stats:viewed");
        Map<String, Double> clicks = getScoreMap("ad:stats:clicked");
        Map<String, Double> actions = getScoreMap("ad:stats:actioned");
        Map<String, Double> ecpm = getScoreMap("ad:ecpm:base");
        Map<String, RuntimeStats> result = new HashMap<>();
        for (String adId : adIds) {
            result.put(adId, new RuntimeStats(
                    views.getOrDefault(adId, 0.0).longValue(),
                    clicks.getOrDefault(adId, 0.0).longValue(),
                    actions.getOrDefault(adId, 0.0).longValue(),
                    ecpm.getOrDefault(adId, 0.0)));
        }
        return result;
    }

    public double getScoreTotal(String key) {
        return getScoreMap(key).values().stream().mapToDouble(Double::doubleValue).sum();
    }

    public List<Map.Entry<String, Double>> getTopBaseEcpm(int limit) {
        Set<org.springframework.data.redis.core.ZSetOperations.TypedTuple<String>> tuples =
                redisTemplate.opsForZSet().reverseRangeWithScores("ad:ecpm:base", 0, Math.max(0, limit - 1));
        if (tuples == null) return List.of();
        return tuples.stream()
                .filter(tuple -> tuple.getValue() != null && tuple.getScore() != null)
                .map(tuple -> Map.entry(tuple.getValue(), tuple.getScore()))
                .toList();
    }

    private Map<String, Double> getScoreMap(String key) {
        Set<org.springframework.data.redis.core.ZSetOperations.TypedTuple<String>> tuples =
                redisTemplate.opsForZSet().rangeWithScores(key, 0, -1);
        if (tuples == null || tuples.isEmpty()) return Map.of();
        Map<String, Double> result = new HashMap<>(tuples.size());
        for (var tuple : tuples) {
            if (tuple.getValue() != null && tuple.getScore() != null) {
                result.put(tuple.getValue(), tuple.getScore());
            }
        }
        return result;
    }

    public void storeAdMetadata(String adId, Map<String, String> metadata) {
        String key = adDetailKey(adId);
        redisTemplate.opsForHash().putAll(key, metadata);
    }

    public void removeAdIndex(String adId, List<String> locations, List<String> keywords) {
        for (String location : locations) {
            redisTemplate.opsForSet().remove(locationKey(location), adId);
        }
        for (String keyword : keywords) {
            redisTemplate.opsForSet().remove(wordIndexKey(keyword), adId);
        }
        redisTemplate.opsForZSet().remove("ad:ecpm:base", adId);
        redisTemplate.delete(adDetailKey(adId));
        log.info("[Index] 广告 {} 索引已移除", adId);
    }

    public long matchLocation(List<String> locationTokens, String tempKey) {
        if (locationTokens == null || locationTokens.isEmpty()) {
            return 0;
        }

        String[] keys = locationTokens.stream()
                .map(this::locationKey)
                .toArray(String[]::new);

        Long result = redisTemplate.opsForSet().unionAndStore(keys[0],
                Arrays.asList(Arrays.copyOfRange(keys, 1, keys.length)), tempKey);

        if (result != null) {
            redisTemplate.expire(tempKey, indexTtlSeconds, TimeUnit.SECONDS);
        }

        log.debug("[Index] 位置匹配: {} tokens → {} candidates (key={})",
                locationTokens.size(), result, tempKey);
        return result != null ? result : 0;
    }


    public long matchKeywords(List<String> keywords, String tempKey) {
        if (keywords == null || keywords.isEmpty()) {
            return 0;
        }

        String[] keys = keywords.stream()
                .map(this::wordIndexKey)
                .toArray(String[]::new);

        // 使用 SINTERSTORE 进行交集运算
        Long result = redisTemplate.opsForSet().intersectAndStore(keys[0],
                Arrays.asList(Arrays.copyOfRange(keys, 1, keys.length)), tempKey);

        if (result != null) {
            redisTemplate.expire(tempKey, indexTtlSeconds, TimeUnit.SECONDS);
        }

        log.debug("[Index] 关键词匹配: {} keywords → {} ads", keywords.size(), result);
        return result != null ? result : 0;
    }

    public long matchSynonyms(List<List<String>> synonymGroups, String tempKey) {
        List<String> allKeys = new ArrayList<>();
        for (List<String> group : synonymGroups) {
            for (String word : group) {
                allKeys.add(wordIndexKey(word));
            }
        }

        if (allKeys.isEmpty()) return 0;

        Long result = redisTemplate.opsForSet().unionAndStore(allKeys.get(0),
                allKeys.subList(1, allKeys.size()), tempKey);

        if (result != null) {
            redisTemplate.expire(tempKey, indexTtlSeconds, TimeUnit.SECONDS);
        }
        return result != null ? result : 0;
    }

    public long excludeKeywords(String sourceKey, List<String> excludeWords, String tempKey) {
        if (excludeWords == null || excludeWords.isEmpty()) {
            redisTemplate.opsForSet().unionAndStore(List.of(sourceKey), tempKey);
            return redisTemplate.opsForSet().size(tempKey);
        }

        String[] excludeKeys = excludeWords.stream()
                .map(this::wordIndexKey)
                .toArray(String[]::new);

        // SDIFFSTORE: sourceKey - excludeKeys
        Long result = redisTemplate.opsForSet().differenceAndStore(
                sourceKey, Arrays.asList(excludeKeys), tempKey);

        if (result != null) {
            redisTemplate.expire(tempKey, indexTtlSeconds, TimeUnit.SECONDS);
        }
        return result != null ? result : 0;
    }

    public Double getBaseEcpm(String adId) {
        return redisTemplate.opsForZSet().score("ad:ecpm:base", adId);
    }

    public void updateBaseEcpm(String adId, double ecpm) {
        redisTemplate.opsForZSet().add("ad:ecpm:base", adId, ecpm);
    }

    public Set<String> getTopEcpmAds(String zsetKey, int limit) {
        return redisTemplate.opsForZSet().reverseRange(zsetKey, 0, limit - 1);
    }

    public Map.Entry<String, Double> getTopScore(String zsetKey) {
        Set<org.springframework.data.redis.core.ZSetOperations.TypedTuple<String>> tuples =
                redisTemplate.opsForZSet().reverseRangeWithScores(zsetKey, 0, 0);

        if (tuples != null && !tuples.isEmpty()) {
            org.springframework.data.redis.core.ZSetOperations.TypedTuple<String> top = tuples.iterator().next();
            return Map.entry(top.getValue(), top.getScore());
        }
        return null;
    }

    public void setWordEcpm(String word, String adId, double additionValue) {
        String key = wordEcpmKey(word);
        redisTemplate.opsForZSet().add(key, adId, additionValue);
    }

    public Set<org.springframework.data.redis.core.ZSetOperations.TypedTuple<String>> getWordEcpm(String word) {
        return redisTemplate.opsForZSet().rangeWithScores(wordEcpmKey(word), 0, -1);
    }

    public long zsetIntersect(String destKey, List<String> keys, List<Double> weights) {
        if (keys.size() < 2) return 0;

        redisTemplate.opsForZSet().intersectAndStore(
                keys.get(0),
                keys.subList(1, keys.size()),
                destKey,
                org.springframework.data.redis.connection.zset.Aggregate.SUM,
                org.springframework.data.redis.connection.zset.Weights.of(
                        weights.stream().mapToDouble(Double::doubleValue).toArray())
        );

        Long size = redisTemplate.opsForZSet().size(destKey);
        if (size != null) {
            redisTemplate.expire(destKey, targetingTtlSeconds, TimeUnit.SECONDS);
        }
        return size != null ? size : 0;
    }

    public long zsetUnion(String destKey, List<String> keys,
                           org.springframework.data.redis.connection.zset.Aggregate aggregate) {
        if (keys.isEmpty()) return 0;

        redisTemplate.opsForZSet().unionAndStore(
                keys.get(0),
                keys.subList(1, keys.size()),
                destKey,
                aggregate
        );

        Long size = redisTemplate.opsForZSet().size(destKey);
        if (size != null) {
            redisTemplate.expire(destKey, targetingTtlSeconds, TimeUnit.SECONDS);
        }
        return size != null ? size : 0;
    }

    public long zsetUnionWeighted(String destKey, List<String> keys, List<Double> weights,
                                   org.springframework.data.redis.connection.zset.Aggregate aggregate) {
        if (keys.isEmpty()) return 0;

        redisTemplate.opsForZSet().unionAndStore(
                keys.get(0),
                keys.subList(1, keys.size()),
                destKey,
                aggregate,
                org.springframework.data.redis.connection.zset.Weights.of(
                        weights.stream().mapToDouble(Double::doubleValue).toArray())
        );

        Long size = redisTemplate.opsForZSet().size(destKey);
        if (size != null) {
            redisTemplate.expire(destKey, targetingTtlSeconds, TimeUnit.SECONDS);
        }
        return size != null ? size : 0;
    }

    public void incrementViewCount(String adId) {
        redisTemplate.opsForZSet().incrementScore("ad:stats:viewed", adId, 1);
    }

    public void incrementClickCount(String adId) {
        redisTemplate.opsForZSet().incrementScore("ad:stats:clicked", adId, 1);
    }

    public void incrementActionCount(String adId) {
        redisTemplate.opsForZSet().incrementScore("ad:stats:actioned", adId, 1);
    }

    public Long getViewCount(String adId) {
        Double score = redisTemplate.opsForZSet().score("ad:stats:viewed", adId);
        return score != null ? score.longValue() : 0L;
    }
	
    public Long getClickCount(String adId) {
        Double score = redisTemplate.opsForZSet().score("ad:stats:clicked", adId);
        return score != null ? score.longValue() : 0L;
    }

    public Long getActionCount(String adId) {
        Double score = redisTemplate.opsForZSet().score("ad:stats:actioned", adId);
        return score != null ? score.longValue() : 0L;
    }

    private String locationKey(String location) {
        return KEY_PREFIX + "idx:location:" + location;
    }

    private String wordIndexKey(String word) {
        return KEY_PREFIX + "idx:word:" + word.toLowerCase();
    }

    private String adDetailKey(String adId) {
        return KEY_PREFIX + "detail:" + adId;
    }

    private String wordEcpmKey(String word) {
        return KEY_PREFIX + "ecpm:word:" + word.toLowerCase();
    }
}
