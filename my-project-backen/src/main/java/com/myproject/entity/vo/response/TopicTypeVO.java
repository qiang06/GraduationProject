package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 分类信息（前端 store 缓存它来渲染分类 chips 与 TopicTag 颜色）。
 *
 * <p>前端会在最前面插一个 {@code id=0} 的伪分类「全部」，所以用 {@code int} 也能容纳；
 * {@code anonymous} 决定该分类下的帖子是否匿名展示。
 *
 * <p>职责与位置：实体层 vo.response，对应 DTO {@code entity/dto/TopicType}；
 * 由论坛的 {@code GET /api/forum/types} 与管理端分类接口下发，
 * 前端拿到后存进 Pinia store 的 {@code forum.types}，发帖下拉框、分类 chips、
 * {@code TopicTag} 的配色全部从这份缓存里取。
 * <p>设计要点：{@code code} 与 {@code id} 同时下发是两套寻址方式——{@code id} 用于
 * {@code /api/forum/list?type=} 的筛选，{@code code} 用于前端路由（lost/activity/confession）
 * 与「该分类要不要匿名、要渲染哪些 extra 字段」的判断；{@code color} 直接是 CSS 颜色串，
 * 前端不做二次映射，新增分类只要填对颜色就自动生效。
 * <p>已知坑：① 前端「全部」是 id=0 的伪分类，发帖下拉框必须过滤掉 {@code id > 0}，
 * 否则「全部」会被当成可发布类型；② {@code code} 创建后不可修改，前端编辑分类时要禁用该输入框，
 * 否则改掉 code 会让已有的分类路由和 extra 白名单全部失配。
 */
@Data
public class TopicTypeVO {
    /** 分类 id（db_topic_type.id）；「全部」是前端插入的伪分类 id=0，不来自本接口 */
    int id;
    /** 分类名，如「失物招领」；分类 chips 与管理端列表的展示文本 */
    String name;
    /** 分类简介（列名是 MySQL 保留字 desc，实体上加了反引号）；一句话说明该分类发什么内容 */
    String desc;
    /** 标签颜色 #RRGGBB；TopicTag 与分类 chips 直接把它当 CSS 值用，不合法会导致标签没底色 */
    String color;
    /** 分类标识，创建后不可修改（前端路由按它区分类别页面）；也用于判断要不要匿名与渲染哪些 extra 字段 */
    String code;
    /** 该分类是否匿名展示：true 时列表里 uid 一律为 null、详情对旁观者显示「匿名同学」 */
    Boolean anonymous;
}
