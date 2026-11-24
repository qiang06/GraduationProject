package com.myproject.entity.vo.response;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import lombok.Data;

/**
 * 天气数据。
 *
 * <p>直接把和风云 API 的三段原始结构透传给前端，不再建强类型：
 * 和风字段随套餐变化，强类型会频繁改代码。结果在 Redis {@code weather:cache:} 缓存 1 小时。
 */
@Data
public class WeatherVO {
    /** 城市信息（location 段） */
    JSONObject location;
    /** 实时天气（now 段，含温度、图标 code、文字描述） */
    JSONObject now;
    /** 逐小时预报（hourly 段） */
    JSONArray hourly;
}
