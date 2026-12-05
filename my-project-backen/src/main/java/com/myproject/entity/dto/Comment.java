package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.myproject.entity.BaseData;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 评论表 {@code db_topic_comment}，用 {@code quote} + {@code root_id} 表示一棵多级评论树。
 *
 * <p>顶层评论 {@code root_id} 等于自身 id；回复继承父评论的 {@code rootId}。
 * 分页只按顶层评论做，再一次性取出本页所有 {@code root_id} 的后代建树，
 * 因此「评论总数」和「顶层数」是两个不同的数（见 CommentPageVO）。
 *
 * <p>架构位置：这是 MyBatis-Plus 直接映射的持久化 DTO，只负责「一行表数据 ↔ 一个对象」，
 * 不承载业务方法；树的组装、匿名过滤、旧数据兼容都在 CommentServiceImpl 里做。
 *
 * <p>关键设计与坑：① 字段名与列名不一致的（{@code quote}、{@code root_id}）显式写 {@code @TableField}，
 * {@code content}、{@code time} 与列名一致故省略注解，靠框架的驼峰／下划线映射；<br>
 * ② 实现 {@link BaseData} 后可用反射把同名字段拷进 CommentVO，所以改字段名必须同步改 VO，
 * 否则那个字段会静默变成 null 而不是编译报错；<br>
 * ③ {@code quote} 在历史数据里用 -1 表示顶层（jwt-1.0 迁移产物），p4 脚本已统一改成 NULL，
 * 但读代码时仍要按「可能为 null」防御。
 */
@Data
@TableName("db_topic_comment")
@AllArgsConstructor
@NoArgsConstructor
public class Comment implements BaseData {
    /** 主键，自增 */
    // IdType.AUTO 交给 MySQL 的 AUTO_INCREMENT，插入时该字段留空，回填由框架完成
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 评论者账号 id */
    // 只有作者本人能删自己的评论（楼主额外可删本帖下任意评论），权限判断就靠这个 uid 与登录态比对
    @TableField("uid")
    Integer uid;
    /** 所属帖子 id */
    // 分页查询按 tid 过滤；删帖时按 tid 级联清评论，所以它上有索引
    @TableField("tid")
    Integer tid;
    /** 评论内容，sanitize 后的 HTML（历史数据可能是 Quill Delta JSON） */
    // 列名与字段名一致，省略 @TableField；两种格式在 Service 读取时统一归一化
    String content;
    /** 发表时间 */
    // 由服务端写入当前时间，不信任前端；顶层评论列表按它正序排，让对话按时间线阅读
    Date time;
    /** 直接父评论 id；为 {@code null} 表示顶层评论（旧数据用 -1 表示顶层） */
    // 列名是 MySQL 保留字 quote，必须显式标注，且只能作为直接父指针，不参与建树（建树用 rootId）
    @TableField("quote")
    Integer quote;
    /** 顶层评论 id：顶层评论等于自身 id，回复继承父评论的 rootId */
    // 一次 IN 查询就能把本页所有楼层的回复捞出来，避免逐层递归查库造成的 N+1
    @TableField("root_id")
    Integer rootId;
}
