package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.TopicType;
import org.apache.ibatis.annotations.Mapper;

/**
 * 帖子分类表 {@code db_topic_type} 的数据访问层。
 *
 * <p>分类数量很少且几乎不变，Service 侧读出来后会放进 Redis 缓存，
 * 所以这里保持纯 {@link BaseMapper}，不做任何自定义查询。
 */
@Mapper
public interface TopicTypeMapper extends BaseMapper<TopicType> {

}
