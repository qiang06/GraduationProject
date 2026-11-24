package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 和风天气城市检索结果，供前端「切换城市」使用。
 * id 是字符串而不是 int：和风对境外城市使用 F3E5 这类非数字 ID，转 int 会炸。
 */
@Data
public class CityVO {
    /** 和风城市 ID，选中后按它查天气（存 localStorage {@code forum:weatherCity}） */
    private String id;
    /** 城市名 */
    private String name;
    /** 一级行政区（省） */
    private String adm1;
    /** 二级行政区（市/区） */
    private String adm2;
    /** 国家 */
    private String country;
    /** 纬度 */
    private String lat;
    /** 经度 */
    private String lon;
}
