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
 *
 * <p>架构位置：由 {@code InteractionController} 调用，只做「关系行的增删」与「读快照」；
 * 帖子是否可见/屏蔽的过滤在前一层（{@code TopicServiceImpl}）负责，本类只判帖子是否存在。
 *
 * <p>已知设计取舍：切换操作是「先 count 再 insert/delete」两步，不是原子操作。
 * 高并发下同一用户连点两次可能两个线程都读到 0 而各插一行，
 * 此时靠 {@code (tid, uid)} 唯一索引让第二条插入失败，接口报错而不是产生重复数据。
 */
@Service
public class InteractionServiceImpl implements InteractionService {
    /** 帖子表：用于校验帖子存在，以及取楼主 uid 发通知 */
    @Resource TopicMapper topicMapper;
    /** 点赞关系表：一行代表一次赞，(tid,uid) 唯一，计数也靠它的行数 */
    @Resource TopicInteractLikeMapper likeMapper;
    /** 收藏关系表：结构与点赞表完全一致，只是语义不同 */
    @Resource TopicInteractCollectMapper collectMapper;
    /** 通知服务：新增互动时给楼主写一条站内消息 */
    @Resource NotificationService notificationService;

    /**
     * 查询互动状态；帖子不存在时返回 {@code null}（Controller 转成 400）。
     */
    @Override
    public TopicInteractionVO getTopicInteraction(int tid, int uid) {
        // 先查帖子：帖子不存在就没必要跑那 4 次 count，也避免给已删除帖子返回一堆 0
        Topic topic = topicMapper.selectById(tid);
        // 不存在返回 null，由 Controller 统一转成「帖子不存在」的 400
        if (topic == null) return null;
        // 帖子存在则组装计数与当前用户状态
        return snapshot(tid, uid);
    }

    /**
     * 切换点赞：已赞则删除关系行，未赞则插入并通知楼主。
     */
    @Override
    public TopicInteractionVO toggleLike(int tid, int uid) {
        // 先确认帖子存在，否则会给一个不存在的 tid 插关系行，留下永远查不到的脏数据
        ensureTopic(tid);
        // 精确定位「这个用户对这篇帖子」的那一行：两个条件都要带，缺 uid 会误删别人的赞
        LambdaQueryWrapper<TopicInteractLike> q = new LambdaQueryWrapper<TopicInteractLike>()
                .eq(TopicInteractLike::getTid, tid).eq(TopicInteractLike::getUid, uid);
        // count > 0 说明已赞 → 这次是取消
        if (likeMapper.selectCount(q) > 0) {
            // 直接按同一条件删除，取消点赞不发通知（避免楼主收到「某人取消了赞」的噪音）
            likeMapper.delete(q);
        } else {
            // 未赞 → 插入关系行，时间取当前时刻，供「最近点赞」类需求使用
            likeMapper.insert(new TopicInteractLike(tid, uid, new Date()));
            // 只有新增才通知楼主；type 用 like，前端可据此显示不同图标
            notifyOwner(tid, uid, "帖子收到新点赞", "有人点赞了你的帖子", "like");
        }
        // 无论增删都回读一次快照，前端拿到的数字与状态永远以数据库为准，不用自己加减
        return snapshot(tid, uid);
    }

    /**
     * 切换收藏：逻辑与点赞完全对称，只是表与通知文案不同。
     */
    @Override
    public TopicInteractionVO toggleCollect(int tid, int uid) {
        // 同样先校验帖子存在，防止给已删帖子插收藏行
        ensureTopic(tid);
        // 定位当前用户的收藏关系行，(tid,uid) 双条件与唯一索引一致
        LambdaQueryWrapper<TopicInteractCollect> q = new LambdaQueryWrapper<TopicInteractCollect>()
                .eq(TopicInteractCollect::getTid, tid).eq(TopicInteractCollect::getUid, uid);
        // 已收藏 → 本次为取消收藏
        if (collectMapper.selectCount(q) > 0) {
            // 取消收藏静默处理，不写通知
            collectMapper.delete(q);
        } else {
            // 未收藏 → 插入关系行
            collectMapper.insert(new TopicInteractCollect(tid, uid, new Date()));
            // 收藏通知文案与点赞区分，type=collect 让前端图标不同
            notifyOwner(tid, uid, "帖子被收藏", "有人收藏了你的帖子", "collect");
        }
        // 回读快照，保证返回的 collectCount / collected 与实际行数一致
        return snapshot(tid, uid);
    }

    /**
     * 取当前快照：总点赞数、总收藏数，以及当前用户是否已赞/已收藏（共 4 次 count）。
     *
     * <p>四个计数都走 {@code (tid)} / {@code (tid,uid)} 索引，代价可接受；
     * 返回给前端后直接驱动图标高亮与数字。
     */
    private TopicInteractionVO snapshot(int tid, int uid) {
        // 复用同一个 VO，一次性返回四个字段，减少前端请求次数
        TopicInteractionVO vo = new TopicInteractionVO();
        // 该帖总赞数：只按 tid 过滤，走 tid 索引；selectCount 返回 Long，用 toIntExact 转 int
        vo.setLikeCount(Math.toIntExact(likeMapper.selectCount(new LambdaQueryWrapper<TopicInteractLike>().eq(TopicInteractLike::getTid, tid))));
        // 该帖总收藏数：只按 tid 过滤，走收藏表的 tid 索引
        vo.setCollectCount(Math.toIntExact(collectMapper.selectCount(new LambdaQueryWrapper<TopicInteractCollect>().eq(TopicInteractCollect::getTid, tid))));
        // 当前用户是否已赞：命中 (tid,uid) 唯一索引时最多 1 行，>0 即真
        vo.setLiked(likeMapper.selectCount(new LambdaQueryWrapper<TopicInteractLike>().eq(TopicInteractLike::getTid, tid).eq(TopicInteractLike::getUid, uid)) > 0);
        // 当前用户是否已收藏：同上，走收藏表的 (tid,uid) 索引
        vo.setCollected(collectMapper.selectCount(new LambdaQueryWrapper<TopicInteractCollect>().eq(TopicInteractCollect::getTid, tid).eq(TopicInteractCollect::getUid, uid)) > 0);
        // 四个字段填充完毕，交给 Controller 包进 RestBean
        return vo;
    }

    /**
     * 给楼主写通知，跳转地址固定为帖子详情。
     *
     * <p>自己操作自己的帖子不通知，避免刷屏。
     */
    private void notifyOwner(int tid, int actorUid, String title, String content, String type) {
        // 重新查一次帖子是为了拿楼主 uid；调用方已 ensureTopic 过，这里只防并发删除
        Topic topic = topicMapper.selectById(tid);
        // 帖子刚被删则静默放弃通知；actorUid 等于楼主时不发，自己赞自己不打扰自己
        if (topic != null && !topic.getUid().equals(actorUid)) {
            // 跳转地址写死详情页路由，前端点通知可直接跳到对应帖子
            notificationService.create(topic.getUid(), title, content, type, "/index/topic/" + tid);
        }
    }

    /** 点赞/收藏前确认帖子存在，否则抛 IllegalArgumentException → 400「帖子不存在」 */
    private void ensureTopic(int tid) {
        // 查不到就抛参数异常：交给全局异常处理器转 400，避免返回 null 让调用方漏判
        if (topicMapper.selectById(tid) == null) throw new IllegalArgumentException("帖子不存在");
    }
}
