package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 消息通知项。
 *
 * <p>注意已读字段在这里叫 {@code read}，而实体里必须叫 {@code isRead}：
 * MyBatis-Plus 会把 isRead 映射成 {@code is_read AS read}，而 READ 是 MySQL 保留字，
 * 查询会直接 500。所以由 Service 手动把 isRead 塞进这个 {@code read}（见坑 18）。
 */
@Data
public class NotificationVO {
    /** 通知 id */
    Integer id;
    /** 标题，如「有人评论了你的帖子」 */
    String title;
    /** 内容摘要 */
    String content;
    /** 类型：comment / like / collect / system */
    String type;
    /** 点击后跳转的前端路由 */
    String url;
    /** 产生时间 */
    Date time;
    /** 是否已读：0 未读、1 已读（对应实体 isRead） */
    Integer read;
}
