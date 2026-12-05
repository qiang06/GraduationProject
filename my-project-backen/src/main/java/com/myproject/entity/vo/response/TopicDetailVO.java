package com.myproject.entity.vo.response;

import com.alibaba.fastjson2.JSONObject;
import lombok.Data;

import java.util.Date;

/**
 * 帖子详情（{@code GET /api/forum/detail?id=}）。
 *
 * <p>比列表项多了完整正文、作者资料和当前用户的点赞/收藏状态。
 * 匿名帖对非作者会把 {@code uid}/{@code username} 置空，但库里仍保留真实 uid（见坑 13）。
 *
 * <p>职责与位置：实体层 vo.response，对应 DTO {@code entity/dto/Topic}；
 * 由 {@code TopicPostServiceImpl#getTopicDetail} 组装：反射拷实体字段 → 补分类名/分类 code →
 * 调 {@code buildAuthor} 填 {@code author} → 查互动表填计数与 {@code liked/collected}。
 * <p>设计要点：正文这里是**完整 HTML**（与列表的 {@code TopicPreviewVO} 相反），
 * 因为详情页要 v-html 渲染；{@code type}（id）和 {@code typeName}/{@code typeCode} 同时下发，
 * 前端不用再拿 id 去 store 里查分类，也避免分类改名后旧缓存显示不一致。
 * <p>已知坑：匿名帖的判断必须靠 {@code type.anonymous}，不能只看 {@code uid == null}——
 * 作者本人访问自己的匿名帖时 uid 是真实值；另外 {@code extra} 只含白名单键，
 * 缺失的键不会出现（值为 null），前端要按可选字段处理。
 */
@Data
public class TopicDetailVO {
    /** 帖子 id：评论、点赞、收藏、编辑、删除都以它为准 */
    Integer id;
    /** 标题，纯文本（发帖时已按纯文本判空，不允许只含标签） */
    String title;
    /** 正文 HTML，发帖/编辑时已过 ContentSanitizer 白名单；前端必须 v-html 渲染 */
    String content;
    /** 作者 uid；匿名帖对非作者为 null，作者本人看自己是真实 id（见坑 13） */
    Integer uid;
    /** 作者用户名；匿名帖对非作者为「匿名同学」，账号已注销时为「未知用户」 */
    String username;
    /** 作者头像（MinIO 相对路径）；null 时前端渲染默认头像 */
    String avatar;
    /** 分类 id，对应 db_topic_type.id；注意「全部」是前端伪分类（id=0），不会出现在这里 */
    Integer type;
    /** 分类名，如「失物招领」；与 typeCode 一起下发，省掉前端二次查表 */
    String typeName;
    /** 分类标识（lost/activity/confession 等）；创建后不可改，前端路由与取额外字段靠它 */
    String typeCode;
    /** 类型专属字段（失物招领 item/place/happenedAt/contact/status，校园活动 startAt/endAt/place/organizer）；只含白名单键 */
    JSONObject extra;
    /** 作者资料，已按隐私开关过滤；匿名帖对旁观者只有 username 一个字段有值 */
    TopicAuthorVO author;
    /** 发帖时间；列表按它倒序（置顶优先），前端显示「x 天前」 */
    Date time;
    /** 是否置顶：1 置顶；详情页显示「置顶」角标，排序只在列表接口生效 */
    Integer top;
    /** 是否锁定：1 锁定后禁止评论和编辑（作者也不能编辑），只有管理员能解锁 */
    Integer locked;
    /** 是否屏蔽：1 屏蔽后非作者看不到（管理员例外），作者本人仍能进来看 */
    Integer invisible;
    /** 点赞数：直接数互动表行数，不维护冗余计数器，避免计数与关系漂移 */
    Integer likeCount;
    /** 收藏数：同上，来自 db_topic_interact_collect 的行数 */
    Integer collectCount;
    /** 当前登录用户是否已点赞；未登录不可能走到这里（接口需 ROLE_user），所以恒有明确真假值 */
    boolean liked;
    /** 当前登录用户是否已收藏；前端据此切换「收藏/已收藏」按钮文案 */
    boolean collected;
}
