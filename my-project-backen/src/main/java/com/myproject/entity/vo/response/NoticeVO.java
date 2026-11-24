package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 教务通知详情（含完整正文）。
 *
 * <p>{@code content} 是入库时已 sanitize 的富文本 HTML，前端直接 v-html 渲染。
 */
@Data
public class NoticeVO {
    /** 通知 id */
    Integer id;
    /** 标题 */
    String title;
    /** 分类 */
    String category;
    /** 正文 HTML */
    String content;
    /** 是否置顶：1 置顶 */
    Integer top;
    /** 发布单位 */
    String publisher;
    /** 发布时间 */
    Date publishTime;
    /** 最后修改时间 */
    Date updateTime;
}
