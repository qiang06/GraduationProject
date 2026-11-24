package com.myproject.service;

import com.myproject.entity.dto.Notification;
import com.myproject.entity.vo.response.NotificationVO;
import com.myproject.entity.vo.response.PageVO;

/**
 * 站内通知的业务接口。
 *
 * <p>触发场景：别人评论了我的帖子／回复了我的评论、点赞、收藏，
 * 以及管理端的置顶／锁定／屏蔽／禁言／封禁（{@code type = system}）。
 * 自己对自己的操作不产生通知。
 */
public interface NotificationService {

    /**
     * 写一条通知。失败只记日志，不影响主流程（通知不是关键路径）。
     *
     * @param uid     接收者 uid
     * @param title   标题（如「收到新的评论」）
     * @param content 摘要文本
     * @param type    类型：{@code comment} / {@code like} / {@code collect} / {@code system}
     * @param url     点击后跳转的前端路由（如 {@code /index/topic/12}）
     */
    void create(int uid, String title, String content, String type, String url);

    /**
     * 分页查询我的通知（时间倒序）。
     *
     * @param uid  接收者 uid
     * @param page 页码
     * @param size 每页条数
     * @return 分页结果
     */
    PageVO<NotificationVO> list(int uid, int page, int size);

    /**
     * 统计未读数（导航栏红点用）。
     *
     * @param uid 接收者 uid
     * @return 未读条数
     */
    long unreadCount(int uid);

    /**
     * 把一条通知标为已读。
     *
     * @param uid 接收者 uid，用于校验归属
     * @param id  通知 id
     * @return 是否标记成功（通知不存在或不属于该用户时返回 false）
     */
    boolean markRead(int uid, int id);

    /**
     * 全部标为已读。
     *
     * @param uid 接收者 uid
     * @return 本次更新了多少条
     */
    int markAllRead(int uid);
}
