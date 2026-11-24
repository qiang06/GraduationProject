package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.myproject.entity.BaseData;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 帖子表 {@code db_topic}。
 *
 * <p>正文是 sanitize 后的 HTML；类型专属字段（失物招领的失物/地点、校园活动的起止时间等）
 * 压成 JSON 存进 {@code extra}，键必须在 {@code TopicPostServiceImpl.EXTRA_KEYS} 白名单内。
 * 匿名由分类的 {@code anonymous} 决定，<b>不是</b>把 uid 清空。
 */
@Data
@TableName("db_topic")
@AllArgsConstructor
@NoArgsConstructor
public class Topic implements BaseData {
    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 标题 */
    String title;
    /** 正文 HTML */
    String content;
    /** 作者账号 id；匿名帖在返回给他人时会被置为 null，但库里始终保留 */
    Integer uid;
    /** 分类 id（{@code db_topic_type.id}） */
    Integer type;
    /** 发布时间 */
    Date time;
    /** 是否置顶：非 0 置顶 */
    Integer top;
    /** 管理端锁定：禁止评论/编辑 */
    Integer locked;
    /** 管理端屏蔽：普通用户列表/详情不可见 */
    Integer invisible;
    /** 类型专属字段的 JSON 文本：失物招领 item/place/status、校园活动时间地点等 */
    String extra;
}
