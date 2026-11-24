package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.myproject.entity.BaseData;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 帖子分类表 {@code db_topic_type}，管理员可增删改。
 *
 * <p>分类下有帖子时不允许删除；{@code code} 创建后不可修改（前端编辑时禁用）。
 * 前端列表的筛选 chips 与路由 {@code /index/lost} 等都依赖这里的数据。
 */
@Data
@TableName("db_topic_type")
@AllArgsConstructor
@NoArgsConstructor
public class TopicType implements BaseData {
    /** 主键，自增；前端「全部」是 id=0 的伪分类，不落库 */
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 分类名，展示在列表/详情标签上 */
    String name;
    /** 分类简介，列表页标题下的副标题 */
    @TableField("`desc`")
    String desc;
    /** 标签颜色，前端 TopicTag 直接用它上色 */
    String color;
    /** 稳定的业务标识：lost / activity / confession / chat ...，路由与匿名判断都用它 */
    String code;
    /** 该分类是否匿名展示（表白墙为 true） */
    Boolean anonymous;
}
