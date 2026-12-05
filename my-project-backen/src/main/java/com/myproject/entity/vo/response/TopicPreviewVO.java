package com.myproject.entity.vo.response;

import com.alibaba.fastjson2.JSONObject;
import lombok.Data;

import java.util.Date;

/**
 * 帖子广场列表项。
 *
 * <p>这里刻意不包含正文（content）本身。列表页只需要一段纯文本摘要：
 * 正文是富文本 HTML，若整段下发给前端渲染，一页 10 条帖子会连带加载几十张图片，
 * 首屏变慢且排版难以对齐。摘要由服务端提取，保证天然不含标签与图片。
 *
 * <p>职责与位置：实体层 vo.response，对应 DTO {@code entity/dto/Topic}；
 * 由 {@code TopicPostServiceImpl#listTopics}（含管理员分支 {@code listAllTopics}）组装：
 * 反射拷实体字段 → 批量查账号填作者信息 → {@code ContentPreview} 生成 {@code preview}/{@code cover}
 * → 按 tid 分组统计点赞/收藏数，最后装进 {@code PageVO} 下发到帖子广场的无限滚动列表。
 * <p>设计要点：作者信息是**批量查询后逐条回填**，不是每条帖子查一次账号表（一页 10 条就是 10 次往返）；
 * 点赞/收藏数来自关系表分组统计，用 {@code getOrDefault(key, 0)} 兜住「零互动」的帖子，
 * 因为分组统计不会为没有互动的帖子产生行。
 * <p>已知坑：匿名帖的 {@code uid}/{@code username} 在这里直接为 null 或「匿名同学」，
 * 但库里 uid 从未被抹掉（见坑 13），所以任何「按 uid 判匿名」的前端逻辑都是错的，
 * 必须看分类的 {@code anonymous} 标记；{@code cover} 只取正文第一张图，
 * 正文没图时为 null，前端要能接受无封面卡片的排版。
 */
@Data
public class TopicPreviewVO {
    /** 帖子 id：详情跳转 /index/topic/{id}、以及点赞收藏都靠它 */
    Integer id;
    /** 标题，纯文本；过长由前端 CSS 省略，后端不截 */
    String title;
    /** 纯文本摘要，由 ContentPreview 从正文提取，不含任何 HTML 标签与图片 */
    String preview;
    /** 发帖人 uid；匿名帖对旁观者为 null，但库里仍保留真实 uid（见坑 13） */
    Integer uid;
    /** 发帖人用户名；匿名帖为「匿名同学」，账号已注销时为「未知用户」 */
    String username;
    /** 作者头像地址；作者已注销时为 null */
    String avatar;
    /** 正文第一张图片，用作列表封面缩略图；正文无图时为 null */
    String cover;
    /** 分类 id（db_topic_type.id）；只用于筛选与高亮，展示名用 typeName，避免前端再查一次分类表 */
    Integer type;
    /** 分类名，如「失物招领」；与 type 同时下发，分类改名后旧数据也能显示正确的名字 */
    String typeName;
    /** 分类标识（lost/activity/confession 等）：前端据此决定卡片要不要渲染 extra 里的专属字段 */
    String typeCode;
    /** 类型专属字段；无则为 null */
    JSONObject extra;
    /** 发帖时间；列表按 time 倒序，置顶帖排在最前（排序在 SQL 层，不在这里） */
    Date time;
    /** 是否置顶：1 置顶；列表里置顶帖按 top 倒序 + time 倒序排在最前，前端显示角标 */
    Integer top;
    /** 是否锁定：1 锁定后禁止评论与编辑；列表这里主要给卡片加「已锁定」标记 */
    Integer locked;
    /** 是否屏蔽：1 屏蔽。普通列表/收藏/置顶的 SQL 已排除这类帖子，此处多为管理员列表才会见到 1 */
    Integer invisible;
    /** 点赞数；按关系表分组统计，零互动的帖子兜底为 0 */
    Integer likeCount;
    /** 收藏数；同上 */
    Integer collectCount;
}
