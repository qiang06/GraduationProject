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
 */
@Data
@TableName("db_topic_comment")
@AllArgsConstructor
@NoArgsConstructor
public class Comment implements BaseData {
    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 评论者账号 id */
    @TableField("uid")
    Integer uid;
    /** 所属帖子 id */
    @TableField("tid")
    Integer tid;
    /** 评论内容，sanitize 后的 HTML（历史数据可能是 Quill Delta JSON） */
    String content;
    /** 发表时间 */
    Date time;
    /** 直接父评论 id；为 {@code null} 表示顶层评论（旧数据用 -1 表示顶层） */
    @TableField("quote")
    Integer quote;
    /** 顶层评论 id：顶层评论等于自身 id，回复继承父评论的 rootId */
    @TableField("root_id")
    Integer rootId;
}
