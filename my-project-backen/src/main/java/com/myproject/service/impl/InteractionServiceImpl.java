package com.myproject.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.myproject.entity.dto.Topic;
import com.myproject.entity.dto.TopicInteractCollect;
import com.myproject.entity.dto.TopicInteractLike;
import com.myproject.entity.vo.response.TopicInteractionVO;
import com.myproject.mapper.TopicInteractCollectMapper;
import com.myproject.mapper.TopicInteractLikeMapper;
import com.myproject.mapper.TopicMapper;
import com.myproject.service.InteractionService;
import com.myproject.service.NotificationService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.Date;

/**
 * 点赞／收藏实现。
 *
 * <p>核心思想：**关系表的存在与否就是状态**。两张表 {@code (tid, uid)} 唯一，
 * 「已赞」= 能查到这一行，点赞数 = 该帖的行数（{@code selectCount}），
 * 不额外维护冗余计数字段，所以不会出现计数与实际状态不一致的问题。
 *
 * <p>写操作是切换语义，并且**只有新增才发通知**：取消点赞不需要打扰楼主，
 * 自己赞自己也不发（见 {@code notifyOwner}）。
 */
@Service
public class InteractionServiceImpl implements InteractionService {
    @Resource TopicMapper topicMapper;
    @Resource TopicInteractLikeMapper likeMapper;
    @Resource TopicInteractCollectMapper collectMapper;
    @Resource NotificationService notificationService;

    /**
     * 查询互动状态；帖子不存在时返回 {@code null}（Controller 转成 400）。
     */
    @Override
    public TopicInteractionVO getTopicInteraction(int tid, int uid) {
        Topic topic = topicMapper.selectById(tid);
        if (topic == null) return null;
        return snapshot(tid, uid);
    }

    /**
     * 切换点赞：已赞则删除关系行，未赞则插入并通知楼主。
     */
    @Override
    public TopicInteractionVO toggleLike(int tid, int uid) {
        ensureTopic(tid);
        LambdaQueryWrapper<TopicInteractLike> q = new LambdaQueryWrapper<TopicInteractLike>()
                .eq(TopicInteractLike::getTid, tid).eq(TopicInteractLike::getUid, uid);
        if (likeMapper.selectCount(q) > 0) {
            likeMapper.delete(q);
        } else {
            likeMapper.insert(new TopicInteractLike(tid, uid, new Date()));
            notifyOwner(tid, uid, "帖子收到新点赞", "有人点赞了你的帖子", "like");
        }
        return snapshot(tid, uid);
    }

    /**
     * 切换收藏：逻辑与点赞完全对称，只是表与通知文案不同。
     */
    @Override
    public TopicInteractionVO toggleCollect(int tid, int uid) {
        ensureTopic(tid);
        LambdaQueryWrapper<TopicInteractCollect> q = new LambdaQueryWrapper<TopicInteractCollect>()
                .eq(TopicInteractCollect::getTid, tid).eq(TopicInteractCollect::getUid, uid);
        if (collectMapper.selectCount(q) > 0) {
            collectMapper.delete(q);
        } else {
            collectMapper.insert(new TopicInteractCollect(tid, uid, new Date()));
            notifyOwner(tid, uid, "帖子被收藏", "有人收藏了你的帖子", "collect");
        }
        return snapshot(tid, uid);
    }

    /**
     * 取当前快照：总点赞数、总收藏数，以及当前用户是否已赞/已收藏（共 4 次 count）。
     *
     * <p>四个计数都走 {@code (tid)} / {@code (tid,uid)} 索引，代价可接受；
     * 返回给前端后直接驱动图标高亮与数字。
     */
    private TopicInteractionVO snapshot(int tid, int uid) {
        TopicInteractionVO vo = new TopicInteractionVO();
        vo.setLikeCount(Math.toIntExact(likeMapper.selectCount(new LambdaQueryWrapper<TopicInteractLike>().eq(TopicInteractLike::getTid, tid))));
        vo.setCollectCount(Math.toIntExact(collectMapper.selectCount(new LambdaQueryWrapper<TopicInteractCollect>().eq(TopicInteractCollect::getTid, tid))));
        vo.setLiked(likeMapper.selectCount(new LambdaQueryWrapper<TopicInteractLike>().eq(TopicInteractLike::getTid, tid).eq(TopicInteractLike::getUid, uid)) > 0);
        vo.setCollected(collectMapper.selectCount(new LambdaQueryWrapper<TopicInteractCollect>().eq(TopicInteractCollect::getTid, tid).eq(TopicInteractCollect::getUid, uid)) > 0);
        return vo;
    }

    /**
     * 给楼主写通知，跳转地址固定为帖子详情。
     *
     * <p>自己操作自己的帖子不通知，避免刷屏。
     */
    private void notifyOwner(int tid, int actorUid, String title, String content, String type) {
        Topic topic = topicMapper.selectById(tid);
        if (topic != null && !topic.getUid().equals(actorUid)) {
            notificationService.create(topic.getUid(), title, content, type, "/index/topic/" + tid);
        }
    }

    /** 点赞/收藏前确认帖子存在，否则抛 IllegalArgumentException → 400「帖子不存在」 */
    private void ensureTopic(int tid) {
        if (topicMapper.selectById(tid) == null) throw new IllegalArgumentException("帖子不存在");
    }
}
