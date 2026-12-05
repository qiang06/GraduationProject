package com.myproject.service.impl;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.myproject.entity.vo.response.CityVO;
import com.myproject.entity.vo.response.WeatherVO;
import com.myproject.service.WeatherService;
import com.myproject.utils.Const;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

/**
 * 和风天气服务实现
 * 接口返回 GZIP 压缩数据，需要手动解压后再解析
 *
 * <p>架构位置：ForumController 的 {@code /weather}、{@code /weather/city}、
 * {@code /weather/search} 三个接口 → WeatherService → 本类 → 和风天气开放平台（外部 HTTP）。
 * 前端天气卡片右上角的「切换城市」就靠 {@link #searchCities(String)} + {@link #fetchWeatherById(String)}。
 *
 * <p>三条关键设计：
 * <ul>
 *   <li>结果按城市 id 缓存 1 小时（Redis key 前缀 {@code weather:cache:}），
 *       既省额度，也让和风临时挂掉时已缓存的城市还能正常显示；</li>
 *   <li>所有失败都降级成 {@code null} / 空列表，绝不让天气这种附加信息把首页打成 500；</li>
 *   <li>key 从 {@code spring.weather.key} 读（最终来自仓库根 .env），为空时连请求都不发 ——
 *       否则会出现「3ms 就返回失败」的假象，误判成网络问题。</li>
 * </ul>
 *
 * <p>已知坑：和风 geoapi 的 location 参数不能自己做 URLEncoder，
 * RestTemplate 会把 URL 当模板再编码一次，中文会变成 {@code %25E9...} 而查不到城市。
 */
@Slf4j
@Service
public class WeatherServiceImpl implements WeatherService {

    /** 和风「城市查询」接口：坐标或城市名 → 城市 id 与行政区信息 */
    private static final String GEO_API = "https://geoapi.qweather.com/v2/city/lookup";
    /** 和风「实况天气」接口：按城市 id 取当前温度、天气现象、风向风力等 */
    private static final String NOW_API = "https://devapi.qweather.com/v7/weather/now";
    /** 和风「24 小时逐小时预报」接口，本类只截取前 5 小时展示 */
    private static final String HOURLY_API = "https://devapi.qweather.com/v7/weather/24h";

    /** 通用 HTTP 客户端；3 秒连接 / 5 秒读取超时在 WebConfiguration 里设置，这里直接复用 */
    @Resource
    RestTemplate rest;

    /** Redis 字符串模板，用来缓存天气结果（key 前缀见 {@code Const.FORUM_WEATHER_CACHE}） */
    @Resource
    StringRedisTemplate template;

    /** 和风天气 API Key；默认空串，未配置时所有对外方法直接降级返回 null / 空列表 */
    @Value("${spring.weather.key:}")
    String key;

    /**
     * 按浏览器定位得到的经纬度取天气。
     *
     * <p>两步走：先把坐标反查成和风城市 id（GEO_API），再按 id 取天气。
     * 不能直接用坐标调实况接口，因为和风 v7 的 weather/now 只接受 location=城市id。
     *
     * @param longitude 经度（前端 Geolocation 给的 WGS84 小数）
     * @param latitude  纬度
     * @return 天气视图对象；未配置 key、城市查不到、网络失败时一律返回 null（前端显示占位）
     */
    @Override
    public WeatherVO fetchWeather(double longitude, double latitude) {
        // key 为空说明 .env 没被加载或环境变量没设：此时请求只会被和风回 401，直接返回省一次往返
        if (key == null || key.isBlank()) {
            log.warn("天气服务未配置 API Key，请设置环境变量 WEATHER_API_KEY 或配置 spring.weather.key");
            return null;
        }
        try {
            // 第一步：把「经度,纬度」反查成城市节点，和风按距离排序返回最近的一个
            JSONObject location = this.lookup(longitude + "," + latitude);
            // 反查不到（海域、境外、坐标非法）就到此为止，不浪费后面两个接口的调用额度
            return location == null ? null : this.weatherFor(location);
        } catch (RestClientException e) {
            // 网络层异常（超时、4xx/5xx、DNS 失败）单独接住：天气是附加信息，不能让首页 500
            log.warn("请求和风天气接口失败: {}", e.getMessage());
            return null;
        } catch (Exception e) {
            // 兜底接住解析类异常（JSON 结构变化、解压失败等），同样降级为 null
            log.warn("获取天气数据失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 按和风城市 id 取天气（前端「切换城市」后走这条，不必每次都定位）。
     *
     * <p>与坐标版相比多一层 Redis 缓存：城市 id 稳定，缓存 key 也稳定，
     * 所以和风临时不可用时还能拿缓存把卡片显示出来。缓存有效期 1 小时（见 {@link #weatherFor}）。
     *
     * @param id 和风城市 id（如 101010100 是北京），前端从城市检索结果里选出来
     * @return 天气视图对象；id 为空、未配置 key、接口失败时返回 null
     */
    @Override
    public WeatherVO fetchWeatherById(String id) {
        // 未配置 key 就完全不发请求：和风会对无 key 请求返回 401，日志刷屏但没有意义
        if (key == null || key.isBlank()) {
            log.warn("天气服务未配置 API Key，请设置环境变量 WEATHER_API_KEY 或配置 spring.weather.key");
            return null;
        }
        // 前端刚点开城市选择还没选时可能传空串，这里直接返回，避免拼出 location= 的空参数请求
        if (id == null || id.isBlank()) {
            return null;
        }
        try {
            // 先查缓存：即使和风暂时不可用，已缓存的天气也能正常显示
            String cache = template.opsForValue().get(Const.FORUM_WEATHER_CACHE + id);
            // 命中缓存直接反序列化成 VO 返回，省掉两次外部 HTTP 调用（也省额度）
            if (cache != null) {
                return JSONObject.parseObject(cache).to(WeatherVO.class);
            }
            // 未命中：先查一次城市库拿 location（前端要显示城市名与所属省市），再取实况与逐小时
            JSONObject location = this.lookup(id);
            // 城市 id 无效（和风返回 code=404）时就此打住，不浪费后面两个请求
            return location == null ? null : this.weatherFor(location);
        } catch (RestClientException e) {
            // 网络层异常：降级返回 null，前端显示「暂无天气」，不影响帖子列表
            log.warn("请求和风天气接口失败: {}", e.getMessage());
            return null;
        } catch (Exception e) {
            // 兜底：反序列化缓存失败（旧版本写入的格式）等异常也不能抛给 Controller
            log.warn("获取天气数据失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 按关键词检索城市，供前端「切换城市」下拉框使用。
     *
     * <p>最多 10 条：和风 geoapi 的 number 参数上限就是 10，多给也不会返回更多。
     *
     * @param keyword 城市名关键词，中文或拼音都可（和风侧做模糊匹配）
     * @return 城市列表；未配置 key、关键词为空、请求失败时返回空列表（不抛异常，前端当「无结果」处理）
     */
    @Override
    public List<CityVO> searchCities(String keyword) {
        // 三个前置条件任一不满足都没必要请求：没 key 会被拒，没关键词会返回全国第一条
        if (key == null || key.isBlank() || keyword == null || keyword.isBlank()) {
            return List.of();
        }
        // 先声明在 try 外：正常路径在 try 里赋值，catch 分支直接 return，不会读到未初始化的值
        JSONObject geo;
        try {
            // 不要自己 URLEncoder：RestTemplate 会对 URL 模板再编码一次，中文会被编成 %25E9...
            geo = this.requestJson(GEO_API + "?location=" + keyword.trim()
                    + "&number=10&lang=zh&key=" + key);
        } catch (Exception e) {
            // 检索失败只影响下拉框，降级成空列表即可，绝不能抛到 Controller 变成 500
            log.warn("检索城市失败: {}", e.getMessage());
            return List.of();
        }
        // geo 为 null 说明响应体为空或解压失败，此时没有 location 节点可读
        JSONArray locations = geo == null ? null : geo.getJSONArray("location");
        // 和风「查不到」返回的是 {"code":"404"} 而不是空数组，所以 null 与 isEmpty 两个条件都要判
        if (locations == null || locations.isEmpty()) {
            return List.of();
        }
        // 预分配与结果等长的容量，避免遍历时反复扩容
        List<CityVO> result = new ArrayList<>(locations.size());
        // 逐条把和风 JSON 的字段搬到 VO 上：两边字段名不完全一致，不能靠反射直接转换
        for (int i = 0; i < locations.size(); i++) {
            // 取第 i 个城市节点，和风保证 location 数组元素是对象
            JSONObject item = locations.getJSONObject(i);
            // 每个城市一个 VO，前端只认下列字段（不含观测数据）
            CityVO vo = new CityVO();
            // 城市 id：后续 /weather/city?id= 与 Redis 缓存 key 都用它
            vo.setId(item.getString("id"));
            // 城市名，如「北京」
            vo.setName(item.getString("name"));
            // 一级行政区（省/直辖市），与 adm2 一起展示成「省 · 市」，用于区分同名城市
            vo.setAdm1(item.getString("adm1"));
            // 二级行政区（地级市/区）
            vo.setAdm2(item.getString("adm2"));
            // 国家，境外城市会带上，前端用来区分国内外
            vo.setCountry(item.getString("country"));
            // 纬度：和风原样给字符串，前端只展示/回传，不做数值运算
            vo.setLat(item.getString("lat"));
            // 经度，同上
            vo.setLon(item.getString("lon"));
            // 收进结果列表，顺序即和风的匹配度排序
            result.add(vo);
        }
        // 返回最多 10 条
        return result;
    }

    /**
     * 按坐标或城市 ID 查和风的城市信息，取第一条
     *
     * <p>location 参数既可以是「经度,纬度」也可以是城市 id，和风两种都认；
     * 坐标反查时可能返回多个近似城市（跨市边界），按距离排序后取第一条即最近的一个。
     *
     * @param location 「经度,纬度」或城市 id，调用方保证非空
     * @return 城市节点；查不到时返回 null（网络异常向上抛，由 public 方法统一 catch）
     */
    private JSONObject lookup(String location) {
        // 拼上 key 直接请求城市库；不带 lang 时和风默认返回中文名
        JSONObject geo = this.requestJson(GEO_API + "?location=" + location + "&key=" + key);
        // 响应可能整体为 null（空包/解压失败），也可能缺 location 节点（和风 code=404）
        JSONArray locations = geo == null ? null : geo.getJSONArray("location");
        // 一个都查不到时打日志留证据：排查「天气卡片空白」第一眼看的就是这条
        if (locations == null || locations.isEmpty()) {
            log.warn("未能从和风天气获取城市信息, location={}, 响应内容: {}", location, geo);
            return null;
        }
        // 只要第一条：坐标反查按距离排序，第一条即最近城市
        return locations.getJSONObject(0);
    }

    /**
     * 先读缓存，没有再请求实况与逐小时；命中缓存时也要能返回完整的 location
     *
     * <p>缓存里存的是整个 WeatherVO 的 JSON（含 location / now / hourly），
     * 所以命中时不必再查城市库；只有未命中才调 {@link #fetchFromAPI} 把 location 补进去。
     *
     * <p>TTL 固定 1 小时：和风免费版实况 10 分钟一更新，但论坛的天气卡片不需要那么实时，
     * 1 小时能把日调用量压到 1/6，也远低于免费额度。
     *
     * @param location 城市节点（来自 lookup），必须含 id
     * @return 天气视图对象；实况或逐小时任一取不到时返回 null，且不写缓存（留给下次重试）
     */
    private WeatherVO weatherFor(JSONObject location) {
        // 缓存 key 只用城市 id、不用坐标：同一城市无论怎么定位都命中同一份缓存
        String id = location.getString("id");
        // 拼完整 key，前缀在 Const 里统一定义，方便运维按前缀批量清理
        String cacheKey = Const.FORUM_WEATHER_CACHE + id;
        // 读缓存；StringRedisTemplate 只能存字符串，所以下面写缓存时要先序列化成 JSON
        String cache = template.opsForValue().get(cacheKey);
        // 命中即返回：fastjson2 按字段名映射回 VO，字段与写入时完全一致
        if (cache != null) {
            return JSONObject.parseObject(cache).to(WeatherVO.class);
        }
        // 未命中：真正打两个外部接口，location 顺带塞进 VO 供前端显示城市名
        WeatherVO vo = this.fetchFromAPI(id, location);
        // 取数失败不缓存：否则一次抖动会让用户整整一小时都看不到天气
        if (vo == null) {
            return null;
        }
        // 写缓存：整个 VO 转 JSON，TTL 1 小时；Redis 不可用时这里抛异常，由上层 catch 降级
        template.opsForValue().set(cacheKey, JSONObject.from(vo).toJSONString(), 1, TimeUnit.HOURS);
        // 直接返回刚取到的数据，不重读缓存（省一次往返）
        return vo;
    }

    /**
     * 真正请求实况 + 逐小时两个接口并组装 WeatherVO。
     *
     * <p>两个接口任一失败就整体返回 null：前端卡片要么完整显示，要么显示占位。
     * 半套数据（只有温度、没有逐小时）会在页面上留一块空白，反而比不显示更难看。
     *
     * @param id       和风城市 id
     * @param location 城市节点，原样放进 VO 供前端渲染城市名
     * @return 组装好的 VO；任一接口无有效数据时返回 null
     */
    private WeatherVO fetchFromAPI(String id, JSONObject location) {
        // 每次新建 VO，不做对象复用：本类是无状态单例，复用成员会有并发安全问题
        WeatherVO vo = new WeatherVO();
        // 城市信息先放进去：无论后面成败，前端都能拿到城市名
        vo.setLocation(location);

        // 请求实况天气，返回体形如 {"code":"200","now":{...}}
        JSONObject now = this.requestJson(NOW_API + "?location=" + id + "&key=" + key);
        // 没有 now 节点说明 key 失效、额度用完或城市 id 非法，按失败处理
        if (now == null || now.getJSONObject("now") == null) {
            log.warn("未能获取实时天气, 响应内容: {}", now);
            return null;
        }
        // 实况节点原样透传：温度、体感、天气现象、风向风力、湿度等字段由前端自取
        vo.setNow(now.getJSONObject("now"));

        // 再请求 24 小时逐小时预报；两次请求串行，因为前端要拿齐两组数据才渲染整张卡片
        JSONObject hourly = this.requestJson(HOURLY_API + "?location=" + id + "&key=" + key);
        // hourly 数组缺失（限流、参数错误）按整体失败处理
        JSONArray hours = hourly == null ? null : hourly.getJSONArray("hourly");
        // 同实况：拿不到逐小时就返回 null，不返回半套数据
        if (hours == null) {
            log.warn("未能获取逐小时天气, 响应内容: {}", hourly);
            return null;
        }
        // 只保留前 5 小时：卡片横向只放 5 格，多传 19 条纯属浪费带宽与渲染开销
        vo.setHourly(new JSONArray(hours.stream().limit(5).toList()));
        // 两组数据齐了才返回
        return vo;
    }

    /**
     * GET 一个和风接口并解析成 JSON，统一处理空响应与 GZIP 解压。
     *
     * <p>用 {@code byte[]} 接收而不是 String：和风返回的是 gzip 二进制，
     * 若让 RestTemplate 按 String 解码会直接乱码 —— 它的 StringHttpMessageConverter 不会自动 gunzip。
     *
     * @param url 已拼好 key 的完整 URL（含 query）
     * @return 解析后的 JSON 对象；空响应或解压失败返回 null（调用方按「无数据」处理）
     */
    private JSONObject requestJson(String url) {
        // 以字节数组接收原始报文，保留 gzip 压缩流
        byte[] data = rest.getForObject(url, byte[].class);
        // 空响应没有任何可解析内容，提前返回并留日志（常见于 key 未生效时的 401 空体）
        if (data == null || data.length == 0) {
            log.warn("和风天气返回空响应: {}", url);
            return null;
        }
        // 交给解压方法处理，解析细节集中在一处
        return this.decompressStringToJson(data);
    }

    /**
     * 把和风返回的 gzip 字节流解压成 UTF-8 字符串，再解析成 JSON。
     *
     * <p>try-with-resources 保证两个流都被关闭；用 1KB 缓冲循环读，
     * 是因为响应体大小不定（城市检索可能几十 KB），一次读全容易多分配内存。
     *
     * <p>坑：若和风某天改为不压缩返回，GZIPInputStream 构造会抛 ZipException，
     * 这里统一 catch IOException 降级成 null，不会让上层变 500。
     *
     * @param data 原始响应字节（gzip 压缩）
     * @return 解析后的 JSON；格式异常或解压失败返回 null
     */
    private JSONObject decompressStringToJson(byte[] data) {
        // 把入参包成字节输入流，再套 GZIPInputStream 解压；输出流收集解压后的明文
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(data));
             ByteArrayOutputStream stream = new ByteArrayOutputStream()) {
            // 1KB 缓冲：天气响应体不大，够用且不必反复申请大数组
            byte[] buffer = new byte[1024];
            // 本轮实际读到的字节数；-1 表示流已结束
            int read;
            // 循环读到流末尾：单次 read 不保证一次读完整个 gzip 流
            while ((read = gzip.read(buffer)) != -1) {
                // 只写实际读到的长度，buffer 尾部可能残留上一轮的数据
                stream.write(buffer, 0, read);
            }
            // 按 UTF-8 解码后解析（和风固定返回 UTF-8，中文城市名不会乱码）
            return JSONObject.parseObject(stream.toString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // 解压或编码异常：记录后返回 null，由上层统一降级成「没有天气数据」
            log.warn("解压和风天气响应失败: {}", e.getMessage());
            return null;
        }
    }

}
