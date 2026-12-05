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
 *
 * <p>调用方很分散：{@code CommentServiceImpl}、{@code InteractionServiceImpl}、
 * 管理端 {@code AdminForumController} / {@code AdminUserController} 都会直接调
 * {@link #create(int, String, String, String, String)}；读取侧只有 {@code NotificationController}
 * （{@code /api/notification/list}、{@code /unread}、{@code /read}、{@code /read-all}）。
 *
 * <p>实现方式与边界：通知是「写扩散」——事件发生时直接往 {@code db_notification} 插一行，
 * 读的时候只按 {@code uid} 查，不联表、不缓存（红点要求「点完立刻变」）。本层不加
 * {@code @Transactional}，写通知不参与调用方的业务事务，避免一条消息写失败把评论/点赞整体回滚。
 *
 * <p>字段命名坑：实体字段必须叫 {@code isRead}（{@code is_read AS read} 会撞 MySQL 保留字，
 * 消息列表直接 500，坑 18），而 VO 里仍叫 {@code read}，转换时手工 set 一次。
 */
public interface NotificationService {

    /**
     * 写一条通知。失败只记日志，不影响主流程（通知不是关键路径）。
     *
     * <p>补充实际行为：当前实现就是一次 {@code insert}，没有 {@code try/catch}，
     * 所以数据库异常仍会向上冒到调用方——注释里的「不影响主流程」是设计意图，
     * 靠的是「调用方不检查返回值」，而不是内部兜住异常。改这里时要保持方法签名 {@code void}：
     * 一旦改成返回结果，所有调用点都得处理失败分支，反而容易写错。
     * <p>不做判重、不做静默过滤：同一人反复点赞会留下多条流水，这是产品预期。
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
     * <p>{@code uid} 既是过滤条件也是越权防护：SQL 里固定拼 {@code uid}，传别人的 id 进来也查不到。
     * 转换时要把实体的 {@code isRead} 手工回填到 VO 的 {@code read}（名字不同，反射拷不过去）。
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
     * <p>走 {@code count(*)} 且带 {@code (uid, is_read)} 两个条件，只数未读；
     * 前端每次进页面调一次，不做缓存，保证「点开消息后红点立刻消失」。
     *
     * @param uid 接收者 uid
     * @return 未读条数，没有未读时为 0（不是 null）
     */
    long unreadCount(int uid);

    /**
     * 把一条通知标为已读。
     *
     * <p>{@code UPDATE ... SET is_read=1 WHERE id=? AND uid=? AND is_read=0}：条件里带 {@code uid}
     * 所以改不动别人的消息，带 {@code is_read=0} 所以已读的再标一次影响 0 行——后者返回 false
     * 但不是错误，前端可以忽略。
     *
     * @param uid 接收者 uid，用于校验归属
     * @param id  通知 id
     * @return 是否标记成功（通知不存在或不属于该用户时返回 false）
     */
    boolean markRead(int uid, int id);

    /**
     * 全部标为已读。
     *
     * <p>一条批量 {@code UPDATE}，条件只有「本人的 + 未读的」，所以重复点击第二次影响 0 行，
     * 天然幂等；返回值给前端用来决定是否刷新列表。
     *
     * @param uid 接收者 uid
     * @return 本次更新了多少条
     */
    int markAllRead(int uid);
}
