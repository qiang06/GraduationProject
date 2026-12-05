package com.myproject.service;

import com.myproject.entity.vo.response.TopicInteractionVO;

/**
 * 帖子点赞／收藏的业务接口。
 *
 * <p>点赞与收藏各有一张关系表（{@code db_topic_interact_like} / {@code db_topic_interact_collect}），
 * {@code (tid, uid)} 唯一；「是否已赞」= 有没有这一行，计数 = 该帖的行数。
 * 因此本接口的写操作都是**切换**语义：已赞则取消，未赞则点赞。
 *
 * <p>只有「新增」才会给楼主发通知，取消不通知；对自己的帖子操作也不发通知。
 *
 * <p>调用方只有 {@code InteractionController}（{@code GET /api/forum/interaction?tid=}、
 * {@code POST /api/forum/interaction/like}、{@code POST /api/forum/interaction/collect}，
 * body 都是 {@code {id}}）。{@code uid} 由 Controller 从 JWT 解析后传入，前端无法指定「替谁点赞」。
 *
 * <p>事务与缓存边界：本层刻意不加 {@code @Transactional}——每次切换只影响一张表的一行
 * （外加一次通知写入），跨表补偿没有意义；也不缓存计数，详情页每次都实时 count，
 * 点赞数小、查询走 {@code (tid,uid)} 与 {@code tid} 索引，换来的是「点完立刻看到数字变」。
 *
 * <p>失败约定：返回 {@code null} 表示帖子不存在（Controller 转 400），其余情况一律返回最新的
 * 计数快照，不再区分「刚点赞」与「刚取消」——前端只看返回的 {@code liked/collected} 取反渲染。
 */
public interface InteractionService {

    /**
     * 查询某帖的互动状态（详情页与列表卡片用）。
     *
     * <p>先确认帖子存在再跑 4 次 count；帖子不存在时返回 {@code null}，不返回「全 0」，
     * 否则前端会以为这是一篇没人互动的帖子。
     *
     * @param tid 帖子 id
     * @param uid 当前登录用户
     * @return 点赞数、收藏数，以及当前用户是否已赞／已收藏；帖子不存在时为 {@code null}
     */
    TopicInteractionVO getTopicInteraction(int tid, int uid);

    /**
     * 切换点赞状态。
     *
     * <p>语义是「切换」不是「点赞」：已赞就删关系行，未赞就插一行并给楼主发一条通知
     * （自己赞自己不通知）。查状态与写入是两步而非原子操作，连点两次若并发进入，
     * 靠 {@code (tid, uid)} 唯一索引兜住，第二条插入失败直接报错，不会产生重复行。
     *
     * @param tid 帖子 id
     * @param uid 当前登录用户
     * @return 切换后的最新计数与状态；帖子不存在时为 {@code null}（Controller 转 400）
     */
    TopicInteractionVO toggleLike(int tid, int uid);

    /**
     * 切换收藏状态。
     *
     * <p>与 {@link #toggleLike(int, int)} 完全同构，只是换了一张关系表、通知文案不同。
     * 收藏不参与「热门排序」等任何业务计算，纯粹是给用户自己用的书签。
     *
     * @param tid 帖子 id
     * @param uid 当前登录用户
     * @return 切换后的最新计数与状态；帖子不存在时为 {@code null}（Controller 转 400）
     */
    TopicInteractionVO toggleCollect(int tid, int uid);
}
