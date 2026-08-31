package com.ad.targeting;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 广告定向引擎主启动类
 *
 * 系统架构概览：
 * ┌──────────────────────────────────────────────────────────┐
 * │                    Ad-Targeting Engine                    │
 * ├──────────┬──────────┬──────────┬────────────────────────┤
 * │ 谓词判定  │ 反向索引  │ eCPM竞价  │   Kafka行为学习闭环    │
 * │(Truth    │(Redis    │(ZSet     │  (Producer→Consumer     │
 * │ Table)   │ Set/ZSet)│ Weighted)│   →CTR→eCPM更新)       │
 * └──────────┴──────────┴──────────┴────────────────────────┘
 */
@SpringBootApplication
public class AdTargetingApplication {

    public static void main(String[] args) {
        SpringApplication.run(AdTargetingApplication.class, args);
    }
}
