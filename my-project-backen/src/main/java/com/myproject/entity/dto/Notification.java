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
 *
 * <p>架构位置：写入分散在 CommentServiceImpl / InteractionServiceImpl / 各管理端 Service 里，
 * 读取统一走 NotificationController（列表 / 未读数 / 单条已读 / 全部已读）。
 * 通知是「一次性快照」——标题和摘要都是产生那一刻的文案，帖子后来改了标题也不会回填，
 * 这样既省掉每次列表查询的联表，也避免历史消息被改写。
 *
 * <p>关键设计与坑：① {@code isRead} 是整张表最容易踩雷的字段，见下面字段注释里的保留字说明；<br>
 * ② {@code type} 是自由字符串而不是枚举：新增通知类型不需要改表与实体，但前端要按它选图标／角标，
 * 未知类型必须能降级展示，不能直接报错；<br>
 * ③ {@code url} 存前端路由而不是帖子 id，因为不同类型跳转目标不同（帖子详情 / 我的收藏 / 管理后台），
 * 放数据库里比在前端写 switch 更好维护；<br>
 * ④ 不实现逻辑删除：用户删除通知会真删，避免表无限膨胀。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@TableName("db_notification")
public class Notification implements BaseData {
    /** 主键，自增 */
    // 单条已读接口 POST /api/notification/read 的入参就是它，因此必须能唯一确定一行
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 接收者账号 id */
    // 列表查询的唯一过滤条件，走索引；注意是「接收者」不是「操作者」，不给操作者自己也写一行
    Integer uid;
    /** 通知标题，如「帖子收到新评论」 */
    // 一句话讲清发生了什么，前端消息列表的粗体行；写死文案不走国际化
    String title;
    /** 通知摘要，通常是帖子标题或评论预览 */
    // 不做长度截断校验之外的加工；过长时前端用 CSS 省略，避免写库时截断丢信息
    String content;
    /** 通知类型：comment / like / collect / system */
    // 前端靠它决定图标与颜色，Service 靠它决定是否合并（目前不合并，一条一记）
    String type;
    /** 点击跳转的前端路由（如 {@code /index/topic/12}），可为空 */
    // 为空表示这条通知不可点（纯提示类），前端不要拼成 href="null"
    String url;
    /** 产生时间 */
    // 服务端写当前时间，列表按它倒序；不受客户端时区影响，排序稳定
    Date time;
    /**
     * 是否已读：0 未读、1 已读。
     *
     * <p>字段名必须是 {@code isRead}：MyBatis-Plus 会把 {@code isRead} 映射成 {@code is_read AS read}，
     * 而 {@code READ} 是 MySQL 保留字，叫 {@code read} 会让消息列表直接 500。VO 里仍叫 {@code read}，在 Service 里手动赋值。
     */
    // 用 Integer 而非 boolean：库里是 TINYINT，MyBatis-Plus 映射 Integer 最稳，未读计数也直接按 0 统计
    @TableField("is_read")
    Integer isRead;
}
