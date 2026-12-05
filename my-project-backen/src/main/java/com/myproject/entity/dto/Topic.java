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
 *
 * <p>架构位置：论坛核心表，向外被至少五条链路读出——帖子广场分页（缓存 2 分钟）、详情、我的收藏、
 * 置顶列表、管理端全量列表。它们共用一个实体，但每个链路都要自己决定「匿名要不要打码、
 * 屏蔽帖要不要排除」，所以过滤逻辑必须留在 Service 里，不要下沉到实体。
 *
 * <p>关键设计与坑：① {@code top}、{@code locked}、{@code invisible} 全是 Integer 而非 boolean，
 * 与库里 TINYINT 对应，排序时直接 {@code ORDER BY top DESC, time DESC}；<br>
 * ② {@code extra} 是 JSON 字符串（不是 JSON 列），序列化／反序列化都在 Service 里做，
 * 键白名单之外的会被丢弃，值会被 jsoup 去标签并截断到 120 字 —— 防的是富文本 XSS 借扩展字段逃逸；<br>
 * ③ 任何改状态（置顶／锁定／屏蔽／已找回）的操作都必须清 Redis 的 {@code topic:preview:} 缓存，
 * 否则列表上的标记不会变，这是本项目出现过的老坑；<br>
 * ④ 匿名只影响出参，{@code uid} 在库里始终保留，删帖与权限判断仍靠它。
 */
@Data
@TableName("db_topic")
@AllArgsConstructor
@NoArgsConstructor
public class Topic implements BaseData {
    /** 主键，自增 */
    // 详情路由 /index/topic/:id 与评论表的 tid 都指向它；删帖时按它级联清评论与互动
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 标题 */
    // 列表卡片主标题，也是关键词搜索的 LIKE 字段；不在此处做长度校验（由 CreateTopicVO 的 @NotBlank/@Size 负责）
    String title;
    /** 正文 HTML */
    // 入库前过 ContentSanitizer 白名单，读取时前端用 v-html 渲染，所以白名单就是安全边界
    String content;
    /** 作者账号 id；匿名帖在返回给他人时会被置为 null，但库里始终保留 */
    // 置 null 只发生在出参 VO 上，本实体对象不要动它，否则同一请求里后续的权限判断会误判成「无作者」
    Integer uid;
    /** 分类 id（{@code db_topic_type.id}） */
    // 关联 db_topic_type 取名称／颜色／是否匿名；id=0 只是前端的「全部」伪分类，不会写进库里
    Integer type;
    /** 发布时间 */
    // 服务端写入，列表第二排序键（top 之后），保证置顶帖也按新到旧排
    Date time;
    /** 是否置顶：非 0 置顶 */
    // 只有管理员能改；普通列表与收藏列表都按它优先，置顶最多取 10 条
    Integer top;
    /** 管理端锁定：禁止评论/编辑 */
    // 锁定后作者自己也不能编辑，这是有意的：锁帖通常用于争议帖，避免一边锁一边改内容
    Integer locked;
    /** 管理端屏蔽：普通用户列表/详情不可见 */
    // 屏蔽是软处理，数据还在；管理员列表仍能看到，详情对非作者返回「帖子不存在」，评论接口返回空列表
    Integer invisible;
    /** 类型专属字段的 JSON 文本：失物招领 item/place/status、校园活动时间地点等 */
    // 存字符串而不是强类型子表，是为了让新增分类只改白名单、不动表结构；代价是读出来要自己判空与容错
    String extra;
}
