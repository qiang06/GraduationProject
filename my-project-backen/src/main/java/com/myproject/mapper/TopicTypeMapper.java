package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.TopicType;
import org.apache.ibatis.annotations.Mapper;

/**
 * 帖子分类表 {@code db_topic_type} 的数据访问层。
 *
 * <p>分类数量很少且几乎不变，Service 侧读出来后会放进 Redis 缓存，
 * 所以这里保持纯 {@link BaseMapper}，不做任何自定义查询。
 *
 * <p>调用方：{@code TopicTypeServiceImpl}（分类列表、管理端增删改）与发帖时的类型校验
 * （类型必须存在，且「全部」这个前端伪分类 id=0 不能用来发帖）。
 *
 * <p>两条业务约束写在这里提醒：{@code code} 创建后不可修改（前端已经禁用输入框，
 * 后端也应在 update 里忽略该字段），分类下还有帖子时禁止删除（否则那些帖子会失去分类、
 * 列表筛选查不出来）。{@code anonymous} 决定该分类的帖子是否匿名 —— 这是匿名功能的唯一开关，
 * 不是把 uid 置空（AGENTS.md 坑 13）。
 */
@Mapper
public interface TopicTypeMapper extends BaseMapper<TopicType> {

}
