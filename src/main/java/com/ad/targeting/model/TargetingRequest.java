package com.ad.targeting.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 定向请求模型 - 广告请求入口
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TargetingRequest {

    private String requestId;

    private UserProfile userProfile;

    private String pageUrl;

    private String pageContent;

    private String slotId;

    @Builder.Default
    private int maxAds = 1;
}
