package com.ad.targeting.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 用户画像模型 - 广告定向的判定对象
 *
 * 每个属性对应一个命题变量：
 *   loc(x)  = 用户 x 的位置
 *   age(x)  = 用户 x 的年龄
 *   gen(x)  = 用户 x 的性别
 *   dev(x)  = 用户 x 的设备
 *   os(x)   = 用户 x 的操作系统
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserProfile {

    private String userId;

    @Builder.Default
    private Location location = new Location();

    private Integer age;

    private String gender;

    private String device;

    private String os;

    private java.util.List<String> interests;

    private java.util.List<String> pageKeywords;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Location {
        private String city;
        private String province;
        private String country;

        public java.util.List<String> toLocationTokens() {
            java.util.List<String> tokens = new java.util.ArrayList<>();
            if (city != null && !city.isEmpty()) tokens.add("city:" + city);
            if (province != null && !province.isEmpty()) tokens.add("province:" + province);
            if (country != null && !country.isEmpty()) tokens.add("country:" + country);
            return tokens;
        }
    }
}
