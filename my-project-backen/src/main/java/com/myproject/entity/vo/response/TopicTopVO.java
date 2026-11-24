package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 置顶帖子条目：只带跳转必需的三样，用于侧栏「置顶」小列表。
 *
 * <p>查询时会排除 {@code invisible=1} 的帖子，最多返回 10 条。
 */
@Data
public class TopicTopVO {
    /** 帖子 id */
    Integer id;
    /** 标题 */
    String title;
    /** 发帖时间 */
    Date time;
}
