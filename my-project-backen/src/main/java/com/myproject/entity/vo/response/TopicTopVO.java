package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 置顶帖子条目：只带跳转必需的三样，用于侧栏「置顶」小列表。
 *
 * <p>查询时会排除 {@code invisible=1} 的帖子，最多返回 10 条。
 *
 * <p>职责与位置：实体层 vo.response，被 {@code TopicPostServiceImpl#listTopTopics} 填充，
 * 对应接口 {@code GET /api/forum/top}，在「帖子广场」右侧或顶部的小列表里使用。
 * <p>设计要点：故意只留 id/title/time——置顶列表只用来点击跳转，多查作者、摘要、封面
 * 都要额外查表和拼装，而这块区域最多 10 行，性价比很低；不含正文也顺带保证了响应体很小。
 * <p>已知坑：① 被屏蔽（{@code invisible=1}）的帖子必须在 SQL 层排除，否则用户点进去
 * 详情接口会返回「帖子不存在」，看起来像坏链接；② 10 条是硬上限，帖子置顶再多也不会撑爆侧栏，
 * 超出的部分在前端无法感知，运营上要靠管理端控制置顶数量。
 */
@Data
public class TopicTopVO {
    /** 帖子 id：前端拼成 /index/topic/{id} 跳详情 */
    Integer id;
    /** 标题，纯文本；过长由前端单行省略，后端不做截断 */
    String title;
    /** 发帖时间；置顶列表内部仍按它排序，前端显示成简短的日期 */
    Date time;
}
