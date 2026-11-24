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
 */
public interface InteractionService {

    /**
     * 查询某帖的互动状态（详情页与列表卡片用）。
     *
     * @param tid 帖子 id
     * @param uid 当前登录用户
     * @return 点赞数、收藏数，以及当前用户是否已赞／已收藏
     */
    TopicInteractionVO getTopicInteraction(int tid, int uid);

    /**
     * 切换点赞状态。
     *
     * @param tid 帖子 id
     * @param uid 当前登录用户
     * @return 切换后的最新计数与状态
     */
    TopicInteractionVO toggleLike(int tid, int uid);

    /**
     * 切换收藏状态。
     *
     * @param tid 帖子 id
     * @param uid 当前登录用户
     * @return 切换后的最新计数与状态
     */
    TopicInteractionVO toggleCollect(int tid, int uid);
}
