package com.myproject.entity.vo.response;

import java.util.List;

/**
 * 评论分页结果。
 *
 * <p>评论是多级树：{@code total} 是顶层评论数，用于分页；
 * {@code allTotal} 是包含所有回复的总数，用于「评论 (x)」的展示。
 * 不能把两者混用，否则翻页页数会算错。
 *
 * <p>职责与位置：{@code GET /api/forum/comments?tid=&page=&size=} 的出参，由
 * {@code CommentServiceImpl#listComments} 通过静态工厂 {@link #of} 组装；前端帖子详情页用它渲染
 * 「评论 (x)」标题和下方的评论树，分页只按顶层评论走。
 * <p>关键设计：用 record 而不是 {@code @Data} 类 —— 它是「查询结果 + 分页元数据」的一次性快照，
 * 字段创建后不该被改，record 顺带给出 equals/hashCode/toString，也让 Jackson 直接按组件名序列化。
 * 泛型 {@code T} 目前固定是 {@code CommentVO}，留成泛型是为了让「分页外壳」与「元素类型」解耦。
 * <p>已知坑：① {@code total} 与 {@code allTotal} 语义不同，前端把 allTotal 当分页总数会导致页码算多、
 * 出现空页；② {@code hasNext} 是构造时按 {@code page < pages} 算出来的死值，不是 getter 方法，
 * 想改判断规则只能改 {@link #of}；③ 帖子被删除或被屏蔽（对非作者）时返回的是「空页」而不是错误码，
 * {@code total/allTotal/pages} 全为 0，前端要能正常渲染成「暂无评论」。
 */
public record CommentPageVO<T>(List<T> items,
                               // 当前页的顶层评论，每个元素内部已挂好 replies 子树；不会是 null，没有数据时是空 List
                               long total,
                               // 顶层评论总数：MyBatis-Plus 分页查询得到的总数，只统计 quote IS NULL 的行
                               long allTotal,
                               // 含所有层级回复的总数（另跑一次 count），只给标题「评论 (x)」用，不参与分页
                               long page,
                               // 当前页码，从 1 开始，原样回显请求参数便于前端对齐状态
                               long size,
                               // 每页顶层评论条数，同样是回显，前端据此计算「第 x-y 条」
                               long pages,
                               // 总页数，由 MyBatis-Plus 的 Page#getPages() 得出；没有数据时是 0 而不是 1
                               boolean hasNext) {
    // 本类只有这一个静态工厂，组件本身是 final 的、也没有 setter，所以「怎么算」全部集中在前一行注释与下方 of()

    /**
     * 由分页参数组装结果，{@code hasNext} 按「当前页 < 总页数」推出。
     *
     * @param items    当前页的顶层评论（已带 replies 树）
     * @param total    顶层评论总数（分页依据）
     * @param allTotal 含所有层级回复的总数（页面标题展示用）
     * @param page     当前页码，从 1 开始
     * @param size     每页条数
     * @param pages    总页数
     */
    public static <T> CommentPageVO<T> of(List<T> items, long total, long allTotal,
                                          long page, long size, long pages) {
        // 唯一一处 new：把 hasNext 收敛成 page < pages 的判断，避免每个调用点各写一套（页面越界时恒为 false）
        return new CommentPageVO<>(items, total, allTotal, page, size, pages, page < pages);
    }
}
