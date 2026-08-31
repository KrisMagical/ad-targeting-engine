package com.ad.targeting.controller;

import com.ad.targeting.model.*;
import com.ad.targeting.service.AdTargetingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/v1/ad")
@RequiredArgsConstructor
public class AdTargetingController {

    private final AdTargetingService targetingService;

    /**
     * 广告定向请求
     *
     * POST /api/v1/ad/target
     *
     * 请求体示例:
     * {
     *   "userProfile": {
     *     "userId": "user001",
     *     "location": { "city": "北京", "province": "北京", "country": "中国" },
     *     "age": 25,
     *     "gender": "M",
     *     "device": "MOBILE",
     *     "os": "Android",
     *     "pageKeywords": ["科技", "手机", "数码"]
     *   },
     *   "pageUrl": "https://example.com/tech/article1",
     *   "maxAds": 3
     * }
     */
    @PostMapping("/target")
    public ResponseEntity<TargetingResponse> targetAds(@RequestBody TargetingRequest request) {
        if (request == null || request.getUserProfile() == null) {
            throw new ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "userProfile 不能为空");
        }
        if (request.getUserProfile().getLocation() == null) {
            throw new ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "用户位置不能为空");
        }
        if (request.getMaxAds() < 1 || request.getMaxAds() > 20) {
            throw new ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "maxAds 必须在 1 到 20 之间");
        }
        if (request.getRequestId() == null) {
            request.setRequestId("req-" + System.currentTimeMillis());
        }
        TargetingResponse response = targetingService.targetAds(request);
        return ResponseEntity.ok(response);
    }

    //记录广告点击
    @PostMapping("/click/{targetingId}")
    public ResponseEntity<Map<String, String>> recordClick(
            @PathVariable String targetingId,
            @RequestParam(required = false) String adId,
            @RequestParam(defaultValue = "false") boolean isAction) {
        targetingService.recordClick(targetingId, adId, isAction);
        return ResponseEntity.ok(Map.of(
                "status", "ok",
                "targetingId", targetingId,
                "eventType", isAction ? "ACTION" : "CLICK"));
    }

    //手动更新广告 eCPM
    @PostMapping("/ecpm/update/{adId}")
    public ResponseEntity<Map<String, Object>> updateEcpm(@PathVariable String adId) {
        targetingService.updateEcpm(adId);
        return ResponseEntity.ok(Map.of("status", "ok", "adId", adId));
    }

    @GetMapping("/ads")
    public ResponseEntity<List<Map<String, Object>>> listAds(
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "100") int limit) {
        return ResponseEntity.ok(targetingService.getAdOverviews(offset, limit));
    }

    @GetMapping("/dashboard/summary")
    public ResponseEntity<Map<String, Object>> dashboardSummary() {
        return ResponseEntity.ok(targetingService.getDashboardSummary());
    }
}
