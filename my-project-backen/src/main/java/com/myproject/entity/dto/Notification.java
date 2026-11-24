package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableField;
import com.myproject.entity.BaseData;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 站内通知 {@code db_notification}，只给「被通知的人」写一行。
 *
 * <p>触发点：评论/回复（{@code comment}）、点赞（{@code like}）、收藏（{@code collect}）、
 * 管理端操作（{@code system}）。自己操作自己的帖子不产生通知。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@TableName("db_notification")
public class Notification implements BaseData {
    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 接收者账号 id */
    Integer uid;
    /** 通知标题，如「帖子收到新评论」 */
    String title;
    /** 通知摘要，通常是帖子标题或评论预览 */
    String content;
    /** 通知类型：comment / like / collect / system */
    String type;
    /** 点击跳转的前端路由（如 {@code /index/topic/12}），可为空 */
    String url;
    /** 产生时间 */
    Date time;
    /**
     * 是否已读：0 未读、1 已读。
     *
     * <p>字段名必须是 {@code isRead}：MyBatis-Plus 会把 {@code isRead} 映射成 {@code is_read AS read}，
     * 而 {@code READ} 是 MySQL 保留字，叫 {@code read} 会让消息列表直接 500。VO 里仍叫 {@code read}，在 Service 里手动赋值。
     */
    @TableField("is_read")
    Integer isRead;
}
