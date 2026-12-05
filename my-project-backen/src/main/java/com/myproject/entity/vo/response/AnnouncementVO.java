package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 论坛公告的读取结果（单行配置，id 恒为 1）。
 *
 * <p>{@code content} 是入库时已 sanitize 过的富文本 HTML，前端直接 v-html 渲染。
 *
 * <p>职责与位置：{@code GET /api/forum/announcement} 的出参，由
 * {@code AnnouncementServiceImpl#current()} 组装（它从 {@code db_forum_announcement} 的 id=1 行拷出字段，
 * 缺行时 new 一个空对象兜底，并把 id 补回 1、标题补成默认文案）。前端 {@code TopicList.vue} 拿它在
 * 帖子广场右上角的卡片里展示，管理端的写入口是 {@code /admin/forum} 顶部的公告编辑区。
 * <p>关键设计：读接口对登录用户开放但没有写接口，写和读走两套 VO/两套路径 —— 读的是「展示快照」，
 * 因此这里不需要校验注解；写的时候 {@code content} 必须按纯文本判空（`<p> </p>` 这种空标签不算内容）。
 * <p>已知坑：① {@code content} 前端用 {@code v-html} 渲染，安全性完全依赖服务端 sanitize，
 * 别为了「支持更多排版」去放开白名单；② 读取时还会再 sanitize 一次，用于清历史脏数据，
 * 所以返回的 HTML 与当初存进去的字符串可能不完全一致，比对字符串来判断「有没有改」会误判。
 */
@Data
public class AnnouncementVO {
    /** 固定为 1 */
    // Service 无论有没有查到行都会 setId(1)，前端据此把保存识别成「更新」而不是「新增」
    Integer id;
    /** 公告标题 */
    // 为空（null 或纯空白）时 Service 会填默认标题，所以正常响应里它不会缺
    String title;
    /** 公告正文 HTML（已过滤 XSS） */
    // 富文本 HTML，不是纯文本；前端不再做转义，直接 v-html 插入，样式由管理端保存的标签决定
    String content;
    /** 上次更新时间 */
    // 保存时由 Service 用 new Date() 生成（不信前端传的时钟），没配置过公告时该字段为 null，前端显示成占位
    Date updateTime;
}
