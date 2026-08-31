package com.ad.targeting.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TargetingResponse {

    private String requestId;

    private String targetingId;

    private List<MatchedAd> matchedAds;

    private long elapsedTimeMs;

    private int totalCandidates;

    private String filterPipelineLog;

    /** Structured execution data consumed by the visual dashboard. */
    private List<PipelineStage> pipelineStages;

    /** Includes both accepted and rejected candidates so filtering is explainable. */
    private List<CandidateEvaluation> candidateEvaluations;

    private int candidateEvaluationsTotal;

    private boolean candidateEvaluationsTruncated;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MatchedAd {
        private String adId;
        private String title;
        private String description;
        private double finalEcpm;
        private double baseEcpm;
        private double additionValue;
        private List<String> matchedKeywords;
        private String landingUrl;
        private Ad.BillingType billingType;
        private int matchedMask;
        private int requiredMask;
        private double matchRate;
        private List<DimensionEvaluation> dimensions;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PipelineStage {
        private String key;
        private String label;
        private int inputCount;
        private int outputCount;
        private long elapsedTimeMs;
        private String detail;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DimensionEvaluation {
        private String dimension;
        private String label;
        private boolean matched;
        private String operator;
        private String expectedValue;
        private String description;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CandidateEvaluation {
        private String adId;
        private String title;
        private boolean matched;
        private int matchedMask;
        private int requiredMask;
        private double matchRate;
        private List<DimensionEvaluation> dimensions;
    }
}
