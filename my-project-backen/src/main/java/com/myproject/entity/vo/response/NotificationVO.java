package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 消息通知项。
 *
 * <p>注意已读字段在这里叫 {@code read}，而实体里必须叫 {@code isRead}：
 * MyBatis-Plus 会把 isRead 映射成 {@code is_read AS read}，而 READ 是 MySQL 保留字，
 * 查询会直接 500。所以由 Service 手动把 isRead 塞进这个 {@code read}（见坑 18）。
 *
 * <p>职责与位置：实体层 vo.response，对应 DTO {@code entity/dto/Notification}；
 * 由 {@code NotificationServiceImpl#list} 分页组装（反射拷贝 + 手动补 read）后下发到
 * 「消息列表」页，未读条数另由 {@code /api/notification/unread} 单独返回。
 * <p>设计要点：{@code type} 与 {@code url} 是「可点击」的关键——评论、回复、点赞、收藏类通知都带具体帖子路由，
 * 前端点一下就 router.push；{@code system} 类里置顶/锁定/屏蔽也会带帖子链接，
 * 只有禁言、封禁两条是 {@code url=null}，前端遇到空值应当渲染成不可点而不是拼出 /index/topic/null。
 * <p>已知坑：字段名 {@code read} 不是笔误而是绕开保留字的既定方案，改回 {@code isRead} 会让列表 500；
 * 另外这里**没有**「发送者 uid」，因为发通知一律不给操作者自己发，前端不需要回查是谁干的。
 */
@Data
public class NotificationVO {
    /** 通知 id：单条标记已读（POST /api/notification/read）时用 */
    Integer id;
    /** 标题，如「有人评论了你的帖子」；纯文本，前端插值输出不走 v-html */
    String title;
    /** 内容摘要，一般是评论正文截断或系统提示语；纯文本 */
    String content;
    /** 类型：comment / reply / like / collect / system；前端按它选图标与配色 */
    String type;
    /** 点击后跳转的前端路由（如 /index/topic/12）；禁言/封禁两条为 null，前端需判空后再决定是否可点 */
    String url;
    /** 产生时间；列表按它倒序，前端显示「x 分钟前」 */
    Date time;
    /** 是否已读：0 未读、1 已读（对应实体 isRead，由 Service 手动赋值，见坑 18） */
    Integer read;
}
