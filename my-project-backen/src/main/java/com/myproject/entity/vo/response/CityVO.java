package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 和风天气城市检索结果，供前端「切换城市」使用。
 * id 是字符串而不是 int：和风对境外城市使用 F3E5 这类非数字 ID，转 int 会炸。
 *
 * <p>职责与位置：{@code GET /api/forum/weather/search?keyword=} 的列表元素，由
 * {@code WeatherServiceImpl#searchCities} 手工逐字段从和风 GeoAPI 的 JSON 搬过来（两边字段名不一致，
 * 不能走反射）；前端天气卡片点「切换城市」时用它弹候选，选中后把 id 记进
 * localStorage 的 {@code forum:weatherCity}，下次直接走 {@code /weather/city?id=}。
 * <p>关键设计：这是**纯展示 DTO**，不实现 {@code BaseData}，也没有对应实体 —— 它的来源是第三方 JSON，
 * 不是数据库行。经纬度同样保留成 String：和风返回的就是字符串，转 double 再转回来只会引入精度/格式差异，
 * 而这两个值在前端只是原样传给下一个接口，不参与计算。
 * <p>已知坑：① 没有匹配结果时返回空数组而不是报错（关键字为空、天气 key 为空也走这条），
 * 前端要区分「没搜到」和「服务出错」；② 结果在 Service 里截断到最多 10 条，翻页并不存在，
 * 想知道有没有更多只能换更精确的关键字；③ 同一城市名在不同省都有（如「朝阳」），
 * 所以前端展示必须带上 adm1 · adm2，只显示 name 会让用户选错。
 */
@Data
public class CityVO {
    /** 和风城市 ID，选中后按它查天气（存 localStorage {@code forum:weatherCity}） */
    // 唯一的稳定标识：名字会重名、经纬度会变，后续查询与缓存 key 都只认这个字符串
    private String id;
    /** 城市名 */
    // 如「北京」，用户看到的主要字样；单独用不足以唯一定位城市
    private String name;
    /** 一级行政区（省） */
    // 省/直辖市，与 adm2 拼成「省 · 市」用于区分同名城市
    private String adm1;
    /** 二级行政区（市/区） */
    // 和风给的次级行政区，境外城市可能为空串，前端拼提示语时要允许缺省
    private String adm2;
    /** 国家 */
    // 和风原样透传（中文），前端一般不展示，留作以后做「只看国内城市」之类的过滤余量
    private String country;
    /** 纬度 */
    // 是字符串不是 double：和风返回什么就透传什么，避免进制转换丢精度、也避免空值解析异常
    private String lat;
    /** 经度 */
    // 同上，仅透传给天气查询接口，后端不做任何数值运算
    private String lon;
}
