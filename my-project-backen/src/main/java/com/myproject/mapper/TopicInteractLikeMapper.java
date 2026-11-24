package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.TopicInteractLike;
import org.apache.ibatis.annotations.Mapper;

/**
 * 帖子点赞关系表 {@code db_topic_interact_like} 的数据访问层。
 *
 * <p>与收藏表结构一致：(uid, tid) 唯一，行存在即表示已点赞，
 * 点赞数直接对该帖做 count 统计，避免维护两处计数导致不一致。
 */
@Mapper
public interface TopicInteractLikeMapper extends BaseMapper<TopicInteractLike> {
}
