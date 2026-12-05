package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 帖子互动的计数与当前用户状态（点赞/收藏按钮的初始渲染数据）。
 *
 * <p>计数直接用点赞/收藏表的行数统计：关系表里有没有这一行就是「有没有点过」，
 * 没有单独的计数字段，所以不存在计数与关系不同步的问题。
 *
 * <p>职责与位置：实体层 vo.response，被 {@code InteractionServiceImpl#getTopicInteraction}
 * 与 {@code toggleLike} / {@code toggleCollect} 共用——读快照、切换后回读快照都是同一个方法
 * {@code snapshot(tid, uid)}，接口是 {@code GET/POST /api/forum/interaction}。
 * <p>设计要点：写操作一律「先改关系行，再回读快照」，返回本 VO 而不是只返回成功标记，
 * 前端拿到的数字与状态永远以数据库为准，不必自己在本地做 +1/-1（连点或换设备时那种本地加减必然错位）。
 * <p>已知坑：{@code getTopicInteraction} 在帖子不存在时返回 null，由 Controller 转 400，
 * 所以前端可能拿到「没有 data」而不是全 0；另外两次 count 与两次 exists 之间没有事务级快照，
 * 高并发下数字可能略微滞后于刚提交的操作，属于可接受的最终一致。
 */
@Data
public class TopicInteractionVO {
    /** 点赞总数：该帖在 db_topic_interact_like 里的行数，帖子不存在时不会走到这里 */
    Integer likeCount;
    /** 收藏总数：该帖在 db_topic_interact_collect 里的行数 */
    Integer collectCount;
    /** 当前用户是否点赞：用 (tid,uid) 精确查询，不能只看 tid，否则会把别人的赞算成自己的 */
    boolean liked;
    /** 当前用户是否收藏：同上，切换按钮文案与样式靠它 */
    boolean collected;
}
