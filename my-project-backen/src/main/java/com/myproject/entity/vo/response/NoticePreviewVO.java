package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 教务通知列表项（不含完整正文）。
 *
 * <p>{@code summary} 是服务端从富文本正文里提取的纯文本摘要，避免列表页一次性下发大量 HTML。
 */
@Data
public class NoticePreviewVO {
    /** 通知 id */
    Integer id;
    /** 标题 */
    String title;
    /** 分类 */
    String category;
    /** 是否置顶：1 置顶（列表排序时置顶优先） */
    Integer top;
    /** 发布单位 */
    String publisher;
    /** 发布时间 */
    Date publishTime;
    /** 纯文本摘要，由正文提取，不含 HTML 标签 */
    String summary;
}
