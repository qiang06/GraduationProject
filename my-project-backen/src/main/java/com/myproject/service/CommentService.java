package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.Comment;
import com.myproject.entity.vo.request.CreateCommentVO;
import com.myproject.entity.vo.response.CommentPageVO;
import com.myproject.entity.vo.response.CommentVO;
import java.util.Map;

/**
 * 帖子评论的业务接口（多级评论树）。
 *
 * <p>数据模型：{@code quote} 是直接父评论，{@code root_id} 是所属顶层评论
 * （顶层的 {@code root_id} 等于自己的 id）。列表按顶层评论分页，
 * 每页的回复一次性查出来在内存里建树，不用递归 SQL。
 *
 * <p>约束：正文过 jsoup 白名单，纯文本 ≤2000 字、HTML ≤20000 字符，回复最多 10 层；
 * 删除父评论会连带删除整棵子树（不做软删除）。
 */
public interface CommentService extends IService<Comment> {

    /**
     * 发表评论或回复。
     *
     * <p>约定返回 {@code Map} 而不是抛异常：Controller 直接把 Map 作为响应体。
     * 成功时含 {@code id}（新评论 id）与 {@code rootId}（所属顶层评论 id，顶层等于自身）；
     * 失败时只有 {@code error} 字段，值为给用户看的中文提示
     * （帖子不存在／已锁定／被封禁／被禁言／过于频繁／内容为空／超长／层级过深等）。
     *
     * @param uid 当前登录用户
     * @param vo  评论内容、所属帖子、被回复的父评论（顶层为 -1 或 null）
     * @return 成功 {@code {id, rootId}}，失败 {@code {error}}
     */
    Map<String, Object> createComment(int uid, CreateCommentVO vo);

    /**
     * 分页查询某帖的评论树。
     *
     * <p>{@code page/size} 分的是**顶层评论**；返回的 {@link CommentPageVO} 里
     * {@code total} 是顶层数（用于分页器），{@code allTotal} 是含所有回复的总数
     * （前端标题「评论 (x)」用它），两者不要混用。
     *
     * @param tid         帖子 id
     * @param page        页码，从 1 开始
     * @param size        每页顶层评论数
     * @param requesterUid 请求者 uid：匿名帖里只有作者本人能看到真实作者，其他人看到「匿名同学」
     * @return 分页结果；帖子被屏蔽且请求者不是作者时返回空列表而不是报错
     */
    CommentPageVO<CommentVO> listComments(int tid, int page, int size, int requesterUid);

    /**
     * 删除评论（作者或楼主可删），连带删除整棵子树。
     *
     * @param uid 当前登录用户
     * @param id  评论 id
     * @return 成功返回 {@code null}，失败返回错误提示（无权限／评论不存在）
     */
    String deleteComment(int uid, int id);
}
