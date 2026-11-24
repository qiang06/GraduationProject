package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.TopicInteractCollect;
import org.apache.ibatis.annotations.Mapper;

/**
 * 帖子收藏关系表 {@code db_topic_interact_collect} 的数据访问层。
 *
 * <p>「有没有收藏」= 关系表里有没有这一行；收藏数 = 该帖的行数统计。
 * 因此这里只需要 insert/delete/count，不需要额外的计数列。
 */
@Mapper
public interface TopicInteractCollectMapper extends BaseMapper<TopicInteractCollect> {
}
