package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 分类信息（前端 store 缓存它来渲染分类 chips 与 TopicTag 颜色）。
 *
 * <p>前端会在最前面插一个 {@code id=0} 的伪分类「全部」，所以用 {@code int} 也能容纳；
 * {@code anonymous} 决定该分类下的帖子是否匿名展示。
 */
@Data
public class TopicTypeVO {
    /** 分类 id */
    int id;
    /** 分类名 */
    String name;
    /** 分类简介（列名是 MySQL 保留字 desc，实体上加了反引号） */
    String desc;
    /** 标签颜色 #RRGGBB */
    String color;
    /** 分类标识，创建后不可修改（前端路由按它区分类别页面） */
    String code;
    /** 该分类是否匿名展示 */
    Boolean anonymous;
}
