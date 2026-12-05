package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 点赞关系表 {@code db_topic_interact_like}，{@code (tid, uid)} 唯一。
 *
 * <p>点赞数就是该 tid 的行数；切换点赞靠插入/删除行，不做计数列，
 * 避免并发下计数与实际关系不一致。
 *
 * <p>架构位置：与 TopicInteractCollect 是同一套「关系表 + 实时 COUNT」设计，
 * 由 InteractionServiceImpl 的 POST /like 切换，详情页与列表页都要读它算点赞数。
 * 这是有意不用 Redis 计数器的取舍：毕业设计规模下 COUNT 足够快，
 * 换来的是「关系行就是唯一真源」，任何时刻不会出现「显示 5 个赞但只有 4 行」。
 *
 * <p>关键设计与坑：① 没有主键列，只有 {@code (tid, uid)} 唯一索引；重复点赞会撞唯一键，
 * 所以要「先查存在性再插或删」，或者把唯一键冲突当成已点赞处理；<br>
 * ② 新增点赞要给楼主写一条 {@code like} 通知，取消点赞<b>不</b>通知 —— 否则反复点赞能刷对方消息；<br>
 * ③ 不实现 {@link com.myproject.entity.BaseData}：前端要的是布尔状态与计数值，不是关系行本身。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@TableName("db_topic_interact_like")
public class TopicInteractLike {
    /** 帖子 id */
    // 与 uid 组成联合唯一键，同时是「算某帖点赞数」时的过滤列
    Integer tid;
    /** 点赞者账号 id */
    // 从登录态取；判断「当前用户是否已点赞」也是按 (tid, uid) 查这一行
    Integer uid;
    /** 点赞时间 */
    // 目前不参与展示，只用于排障时确认点赞发生的先后顺序
    Date time;
}
