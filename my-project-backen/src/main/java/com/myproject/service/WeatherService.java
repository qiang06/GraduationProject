package com.myproject.service;

import com.myproject.entity.vo.response.CityVO;
import com.myproject.entity.vo.response.WeatherVO;

import java.util.List;

/**
 * 天气查询（和风天气 Web API 的封装）。
 * <p>
 * 实现里带 Redis 缓存（{@code weather:cache:} 前缀，1 小时）与手动 GZIP 解压，
 * 城市搜索结果前端会存进 localStorage（{@code forum:weatherCity}），所以这里不负责记忆用户选择。
 */
public interface WeatherService {

	/** 按经纬度查实时天气，前端用浏览器定位拿到坐标后调用 */
	WeatherVO fetchWeather(double longitude, double latitude);

	/** 按和风城市 ID 取天气，供「切换城市」使用 */
	WeatherVO fetchWeatherById(String id);

	/** 按城市名/拼音检索城市，最多 10 条 */
	List<CityVO> searchCities(String keyword);

}
