package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.TopicInteractLike;
import org.apache.ibatis.annotations.Mapper;

/**
 * 帖子点赞关系表 {@code db_topic_interact_like} 的数据访问层。
 *
 * <p>与收藏表结构一致：(uid, tid) 唯一，行存在即表示已点赞，
 * 点赞数直接对该帖做 count 统计，避免维护两处计数导致不一致。
 *
 * <p>调用方：{@code InteractionServiceImpl}（详情页的「我赞过没有 + 总数」、点赞/取消切换）
 * 和帖子列表/详情的点赞数统计。统计走 count 而不是在 {@code db_topic} 上再加一列，
 * 代价是每次都要聚合，好处是不会出现「帖子里写 5 个赞、关系表只有 4 行」的不一致。
 *
 * <p>与收藏表不同：点赞会给楼主写通知，但同样不给自己发；
 * 帖子被删除时关系行要一起清掉，否则会留下指向不存在 tid 的脏数据。
 */
@Mapper
public interface TopicInteractLikeMapper extends BaseMapper<TopicInteractLike> {
}
