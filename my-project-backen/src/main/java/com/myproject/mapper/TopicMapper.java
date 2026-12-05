package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Topic;
import org.apache.ibatis.annotations.Mapper;

/**
 * 帖子主表 {@code db_topic} 的数据访问层。
 *
 * <p>列表分页、分类/关键字筛选、置顶排序都用 {@link BaseMapper} 的条件构造器；
 * 匿名帖在库里仍保存真实 uid，只在出参时按分类的匿名开关决定是否置空。
 *
 * <p>几条必须记住的过滤条件：普通列表、我的收藏、置顶都要排除 {@code invisible = 1}；
 * 详情对非作者遇到屏蔽帖返回「帖子不存在」（管理员例外）；{@code locked = 1} 禁止评论与编辑。
 * 这些条件分散在 {@code TopicPostServiceImpl} 的各个查询里，加新入口时容易漏掉其中一条。
 *
 * <p>{@code extra} 是 JSON 字段（失物招领/校园活动等分类的扩展信息），只接受
 * {@code EXTRA_KEYS} 白名单里的键，读写都要经过那里的校验，别在这里直接拼 JSON。
 *
 * <p>改标题、改状态（已找回）、置顶、屏蔽之后必须清 {@code topic:preview:} 缓存，
 * 否则列表上看到的还是旧标题/旧状态（AGENTS.md 坑 14）。
 */
@Mapper
public interface TopicMapper extends BaseMapper<Topic> {
}
