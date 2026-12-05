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
 * <p>为什么不递归查：MySQL 8 的 CTE 虽然能递归，但评论树的深度受业务限制（最多 10 层），
 * 「一次取本页所有后代 + 内存拼树」既够用又只有两条 SQL，页面上翻页也不会越来越慢。
 * 代价是依赖 {@code root_id} 上的索引（p4 脚本已建），以及必须保证写入时 {@code root_id}
 * 一定被正确继承 —— 回复的父评论是顶层时 {@code root_id = 父 id}，否则继承父的 {@code root_id}。
 *
 * <p>约束：正文过 jsoup 白名单，纯文本 ≤2000 字、HTML ≤20000 字符，回复最多 10 层；
 * 删除父评论会连带删除整棵子树（不做软删除）。
 *
 * <p>写入前还要过几道闸：帖子存在且未被屏蔽、未被锁定，作者没被禁言/封禁，
 * 评论频率 3 秒一次。历史数据里可能是 Quill Delta JSON 或纯文本，
 * 读取时统一经 {@code normalizeContent} 转成安全 HTML（AGENTS.md 坑 21）。
 * 实现见 {@link com.myproject.service.impl.CommentServiceImpl}。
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
     * <p>用 {@code Map} 而不是统一 RestBean 是因为前端评论框要拿 {@code rootId}
     * 判断「这条回复该挂到哪个楼层下面」，属于业务数据而非单纯的成败标志；
     * 但也因此失败信息混在 200 响应里，前端必须显式判断 {@code error} 字段。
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
     * <p>同一页里子回复不受 size 限制，全量返回；层数超过 3 层时前端不再缩进但仍显示
     * 「回复 @xxx」，所以后端不要按视觉层数截断数据。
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
     * <p>两条权限路径：评论作者删自己的，或帖子的楼主删自己帖子下的任意评论。
     * 删的时候按 {@code root_id} 批量删，不做软删除也没有回收站，删了就是没了。
     *
     * @param uid 当前登录用户
     * @param id  评论 id
     * @return 成功返回 {@code null}，失败返回错误提示（无权限／评论不存在）
     */
    String deleteComment(int uid, int id);
}
