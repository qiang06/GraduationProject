package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Topic;
import org.apache.ibatis.annotations.Mapper;

/**
 * 帖子主表 {@code db_topic} 的数据访问层。
 *
 * <p>列表分页、分类/关键字筛选、置顶排序都用 {@link BaseMapper} 的条件构造器；
 * 匿名帖在库里仍保存真实 uid，只在出参时按分类的匿名开关决定是否置空。
 */
@Mapper
public interface TopicMapper extends BaseMapper<Topic> {
}
