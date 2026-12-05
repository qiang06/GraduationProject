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
 *
 * <p>架构位置：这是论坛的「配置表」，被三处共同消费 —— 列表筛选 chips（store 里缓存一份）、
 * 发帖时选分类、以及 {@code typeCode=lost|activity|confession} 这类按分类语义过滤的接口。
 * 因为前端把整张表缓存在 store 里，改动后用户要刷新页面才能看到新分类，这不是 bug。
 *
 * <p>关键设计与坑：① {@code code} 是稳定的业务标识，{@code id} 只是自增主键；
 * 路由与匿名判断都认 code，所以 code 创建后不可改，否则历史帖子会「换了个分类」；<br>
 * ② {@code anonymous} 决定该分类下帖子的可见性策略：列表里 uid 一律置 null，详情／评论只对非作者隐藏。
 * 千万不要用「把 uid 置空」来实现匿名，那样会丢作者信息、作者自己也无法编辑；<br>
 * ③ {@code desc} 是 MySQL 保留字，必须用反引号包住列名，否则建表与查询都会语法错误；<br>
 * ④ 前端「全部」是 id=0 的伪分类，只在内存里拼出来，不落库，所以这里绝不会出现 id=0 的行。
 */
@Data
@TableName("db_topic_type")
@AllArgsConstructor
@NoArgsConstructor
public class TopicType implements BaseData {
    /** 主键，自增；前端「全部」是 id=0 的伪分类，不落库 */
    // 帖子的 type 字段指向它；删分类前要先确认没有帖子在引用，否则会留下孤儿分类 id
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 分类名，展示在列表/详情标签上 */
    // 纯展示文本；同名校验放在 Service 里做（库里没建唯一索引），避免出现两个一模一样的标签
    String name;
    /** 分类简介，列表页标题下的副标题 */
    // 列名 desc 与 MySQL 保留字冲突，反引号是转义而不是列名的一部分，别删
    @TableField("`desc`")
    String desc;
    /** 标签颜色，前端 TopicTag 直接用它上色 */
    // 存 CSS 颜色串，前端不解析；「全部」那个伪分类的渐变色是硬编码在前端的，不在这里
    String color;
    /** 稳定的业务标识：lost / activity / confession / chat ...，路由与匿名判断都用它 */
    // 用可读英文串而不是数字码，是为了让 SQL 与前端路由都能自解释；创建后不可改
    String code;
    /** 该分类是否匿名展示（表白墙为 true） */
    // 用 Boolean 包装类而非 boolean：库里可能为 NULL，基本类型在自动拆箱时会抛 NPE
    Boolean anonymous;
}
