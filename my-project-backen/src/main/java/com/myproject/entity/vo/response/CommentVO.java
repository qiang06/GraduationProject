package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;
import java.util.List;

/**
 * 单条评论（递归结构，{@code replies} 里还是 CommentVO）。
 *
 * <p>匿名帖里非作者看到的 {@code uid}/{@code username} 会被替换成「匿名同学」，
 * 但作者本人看自己的评论仍是真实信息。
 */
@Data
public class CommentVO {
    /** 评论 id */
    Integer id;
    /** 正文 HTML（旧数据读出来时会由 normalizeContent 转成安全 HTML） */
    String content;
    /** 评论人 id，匿名时为 null */
    Integer uid;
    /** 评论人显示名 */
    String username;
    /** 评论人头像路径 */
    String avatar;
    /** 发表时间 */
    Date time;
    /** 直接父评论 id */
    Integer quote;
    /** 顶层评论 id（顶层评论等于自身 id） */
    Integer rootId;
    /** 被回复人的显示名，前端用于「回复 @xxx」；顶层评论为 null */
    String replyToUsername;
    /** 子回复，前端递归渲染（视觉缩进最多 3 层） */
    List<CommentVO> replies;
}
