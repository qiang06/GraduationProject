package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.TopicType;

import java.util.List;

/**
 * 帖子分类的业务接口（{@code db_topic_type}）。
 *
 * <p>分类数量少、几乎不变，读出来的列表会进 Redis 缓存，
 * 发帖下拉框、列表筛选 chips、{@code TopicTag} 配色都依赖它。
 * 注意分类的 {@code code} 创建后不可修改，且分类下还有帖子时不允许删除。
 *
 * <p>与实现的差异（读代码时别被上面那句误导）：这一版 {@code TopicServiceImpl.listTypes()}
 * <b>刻意没有</b>用 Redis 缓存，就是一次 {@code this.list()} 全表查询。理由是分类只有十几条，
 * 一次全表扫描比维护「管理端改完分类要清缓存」便宜得多；代价是改完分类后用户端要刷新页面才看到。
 * 如果以后真加了缓存，这里要补一句缓存 key 与失效时机，否则下一个人会按「无缓存」去推理。
 *
 * <p>另一个真实约束：返回顺序是数据库原序（没有 {@code order by}），
 * 前端的「全部」伪分类（id=0）由 {@code IndexView} 插在最前，不要指望后端保证分类顺序。
 *
 * <p>调用方：{@code ForumController} 的 {@code GET /api/forum/types}（需登录）。
 * 本接口只提供「列出全部」这一个查询，分类的增删改在 {@code TopicPostService}（管理端）。
 */
public interface TopicService extends IService<TopicType> {

    /**
     * 取全部分类（带缓存）。
     *
     * <p>标题里的「带缓存」是早期设计的措辞，当前实现没有缓存，见类注释里的说明；
     * 该方法是纯读、无副作用，不抛业务异常，空库时返回空列表而不是 {@code null}。
     *
     * @return 分类列表，包含前端用的 name/code/color/anonymous 等字段
     */
    List<TopicType> listTypes();
}
