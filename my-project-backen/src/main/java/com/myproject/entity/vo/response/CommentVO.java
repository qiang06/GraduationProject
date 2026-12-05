package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;
import java.util.List;

/**
 * 单条评论（递归结构，{@code replies} 里还是 CommentVO）。
 *
 * <p>匿名帖里非作者看到的 {@code uid}/{@code username} 会被替换成「匿名同学」，
 * 但作者本人看自己的评论仍是真实信息。
 *
 * <p>职责与位置：{@code GET /api/forum/comments} 里 {@code CommentPageVO} 的元素类型，由
 * {@code CommentServiceImpl#buildVO} 递归组装（{@code convert} 负责单条字段与匿名脱敏，
 * {@code buildVO} 负责把子回复挂到 {@code replies}）；前端 {@code CommentItem.vue} 是递归组件，
 * 靠同一个字段名一层层往下渲染。
 * <p>关键设计：树在服务端一次建好，本层返回的 {@code replies} 永远不是 null（没有子回复是空列表），
 * 前端 v-for 不必判空；整棵树的账号信息来自一次 {@code selectBatchIds} 的请求内缓存，
 * 所以这里只有展示需要的 username/avatar，没有手机号等隐私字段。
 * <p>已知坑：① {@code uid} 被置空就是匿名的实现方式（不是把用户名改成星号），前端「点头像进主页」
 * 因此自然失效，别为了排版把 uid 填回来；② 删除权限**不在本 VO 里**，前端 {@code canDelete}
 * 用 {@code uid} 与当前登录用户比对，匿名帖里作者本人看自己评论仍能删 —— 这是有意为之，
 * 所以 uid 的脱敏必须按「查看者是不是本人」来判断；③ {@code content} 是 HTML，
 * 老数据（Quill Delta JSON 或纯文本）在读取时才由 {@code normalizeContent} 转换，
 * 库里存的形状不统一，直接拿去比对字符串会误判。
 */
@Data
public class CommentVO {
    /** 评论 id */
    // 前端滚动定位到新评论、以及删除请求都用它；树结构里父 id (quote) 也指向这个值
    Integer id;
    /** 正文 HTML（旧数据读出来时会由 normalizeContent 转成安全 HTML） */
    // 读取时统一转成 sanitize 后的 HTML 再下发，前端 v-html 渲染；不是纯文本，判空要按纯文本判断
    String content;
    /** 评论人 id，匿名时为 null */
    // 匿名时置 null 而不是 0/空串，前端「是否可删」和「跳主页」都靠它区分
    Integer uid;
    /** 评论人显示名 */
    // 匿名时为「匿名同学」，账号已删或无 uid 时为「未知用户」，正常情况是 db_account.username
    String username;
    /** 评论人头像路径 */
    // MinIO 相对路径（如 /avatar/xxx.png），前端要拼 baseURL + /images；匿名时一并置 null，否则等于没匿名
    String avatar;
    /** 发表时间 */
    // 与实体同名字段直接反射拷贝，顶层评论按它正序排（楼层顺序），前端显示成相对时间
    Date time;
    /** 直接父评论 id */
    // 顶层评论为 null（不是 -1）；旧数据曾用 -1 表示顶层，p4 脚本已改成 NULL，别再兼容 -1
    Integer quote;
    /** 顶层评论 id（顶层评论等于自身 id） */
    // 前端折叠/删除整棵树时按它归组；老数据可能尚未回填，服务端查询时会同时用 id 命中兜底
    Integer rootId;
    /** 被回复人的显示名，前端用于「回复 @xxx」；顶层评论为 null */
    // 只在「有 quote 且父评论仍在本次结果集里」时才填，父评论被删就留 null，前端据此隐藏该行提示
    String replyToUsername;
    /** 子回复，前端递归渲染（视觉缩进最多 3 层） */
    // 服务端已建好整棵树，没有子节点时是空列表而不是 null；层级上限由写入时校验（最多 10 层）
    List<CommentVO> replies;
}
