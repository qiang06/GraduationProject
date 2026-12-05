package com.myproject.entity.vo.response;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import lombok.Data;

/**
 * 天气数据。
 *
 * <p>直接把和风云 API 的三段原始结构透传给前端，不再建强类型：
 * 和风字段随套餐变化，强类型会频繁改代码。结果在 Redis {@code weather:cache:} 缓存 1 小时。
 *
 * <p>职责与位置：实体层 vo.response，由 {@code WeatherServiceImpl} 解析和风响应后填充，
 * 对外是 {@code /api/forum/weather}（按坐标）、{@code /weather/city}（按城市 id）、
 * {@code /weather/search}（城市检索，走的是另一个返回结构）三条接口中的前两条，
 * 前端「天气卡片」直接按字段名取值渲染。
 * <p>设计要点：三个字段保持和风原始 JSON 结构（{@code location}/{@code now}/{@code hourly}），
 * 前端取的键名与官方文档一致，如 {@code now.temp}、{@code now.icon}、{@code now.text}；
 * 一旦换成 Java 强类型，和风改字段名或换套餐少给字段时后端就要跟着改代码并重新发版。
 * <p>已知坑：① 和风返回的是 GZIP 压缩体，解压是 Service 手写的（{@code RestTemplate} 不处理），
 * 这里不加任何包装，压缩相关的问题排查要去 Service；② 缓存键是 {@code weather:cache:} 前缀 + 坐标/城市 id，
 * 同一坐标 1 小时内拿到的是同一份快照，前端要显示「更新时间」得自己读 {@code now.obsTime}；
 * ③ 字段可能缺省（套餐不含逐小时预报时 {@code hourly} 为 null），前端必须判空再遍历。
 */
@Data
public class WeatherVO {
    /** 城市信息（location 段）：含 {@code name}/{@code id}/{@code lat}/{@code lon}，用于卡片显示当前城市名 */
    JSONObject location;
    /** 实时天气（now 段，含温度、图标 code、文字描述）：{@code temp}/{@code feelsLike}/{@code icon}/{@code text}/{@code obsTime} */
    JSONObject now;
    /** 逐小时预报（hourly 段）：数组元素仍是原始对象，套餐不含该段时为 null，前端需判空 */
    JSONArray hourly;
}
