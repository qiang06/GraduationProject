package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 论坛公告的读取结果（单行配置，id 恒为 1）。
 *
 * <p>{@code content} 是入库时已 sanitize 过的富文本 HTML，前端直接 v-html 渲染。
 */
@Data
public class AnnouncementVO {
    /** 固定为 1 */
    Integer id;
    /** 公告标题 */
    String title;
    /** 公告正文 HTML（已过滤 XSS） */
    String content;
    /** 上次更新时间 */
    Date updateTime;
}
