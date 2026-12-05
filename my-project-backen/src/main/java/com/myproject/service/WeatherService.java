package com.myproject.service;

import com.myproject.entity.vo.response.CityVO;
import com.myproject.entity.vo.response.WeatherVO;

import java.util.List;

/**
 * 天气查询（和风天气 Web API 的封装）。
 * <p>
 * 实现里带 Redis 缓存（{@code weather:cache:} 前缀，1 小时）与手动 GZIP 解压，
 * 城市搜索结果前端会存进 localStorage（{@code forum:weatherCity}），所以这里不负责记忆用户选择。
 *
 * <p>调用方：{@code ForumController} 的 {@code GET /api/forum/weather?longitude=&latitude=}、
 * {@code GET /api/forum/weather/city?id=}、{@code GET /api/forum/weather/search?keyword=}，
 * 三个接口都挂在须登录的 {@code /api/forum} 下。前端天气卡片右上角的「切换城市」先调
 * {@link #searchCities(String)} 拿到城市 id，再调 {@link #fetchWeatherById(String)} 落定，
 * 选中的城市由前端自己记在 localStorage，本层不保存任何用户偏好。
 *
 * <p>契约上最重要的一条：<b>所有失败都降级，不抛异常</b>。天气是首页的附加信息，
 * 未配置 API Key、网络超时、和风返回错误码、JSON 结构变化，统一退化成 {@code null} 或空列表，
 * 由前端显示占位文案，绝不能让首页 500。调用方因此**不需要** try/catch，判断返回值即可。
 *
 * <p>两个容易踩的坑：① 没配 key（{@code spring.weather.key}，来自仓库根 {@code .env}）时
 * 连请求都不发，所以接口会在几毫秒内返回空——这是「没配 key」而不是「网络慢」；
 * ② 和风 geoapi 的 {@code location} 参数**不能自己做 URLEncoder**，{@code RestTemplate}
 * 会把 URL 当模板再编码一次，中文变成 {@code %25E9...} 就查不到城市了。
 */
public interface WeatherService {

	/**
	 * 按经纬度查实时天气，前端用浏览器定位拿到坐标后调用
	 *
	 * <p>内部两步：先用 {@code geoapi} 把「经度,纬度」反查成和风城市 id（和风按距离取最近的一个），
	 * 再按 id 取实况。不能直接拿坐标调 {@code weather/now}，那个接口只认城市 id。
	 * 坐标落在海域／境外／非法时反查不到城市，直接降级返回 {@code null}，不浪费后两个接口的调用额度。
	 *
	 * @param longitude 经度（Geolocation 给的 WGS84 小数）
	 * @param latitude  纬度（同上）
	 * @return 天气视图对象；未配置 key、城市查不到、网络或解析失败时返回 {@code null}
	 */
	WeatherVO fetchWeather(double longitude, double latitude);

	/**
	 * 按和风城市 ID 取天气，供「切换城市」使用
	 *
	 * <p>与坐标版相比只差一步：城市 id 由前端直接给出，省掉反查；好处是缓存 key 稳定
	 * （{@code weather:cache:<cityId>}，1 小时），所以和风临时不可用时还能拿旧缓存把卡片撑起来。
	 * {@code id} 为空（用户刚打开选择框还没选）时直接返回 {@code null}，不发请求。
	 *
	 * @param id 和风城市 id，如北京是 {@code 101010100}
	 * @return 天气视图对象；id 为空、未配置 key、接口失败时返回 {@code null}
	 */
	WeatherVO fetchWeatherById(String id);

	/**
	 * 按城市名/拼音检索城市，最多 10 条
	 *
	 * <p>数量上限来自和风 {@code geoapi} 的 {@code number=10}，多给也不会返回更多。
	 * 关键词会先 trim 再拼进 URL，但**不做 URLEncoder**（见类注释的坑）。和风「查不到」时返回的是
	 * {@code {"code":"404"}} 而不是空数组，所以实现里同时判了 {@code null} 与 {@code isEmpty}。
	 *
	 * @param keyword 城市名关键词，中文或拼音都行（和风侧做模糊匹配）
	 * @return 城市列表；未配置 key、关键词为空、请求失败或无结果时返回空列表（不是 {@code null}）
	 */
	List<CityVO> searchCities(String keyword);

}
