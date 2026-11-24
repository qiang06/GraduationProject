package com.myproject.entity.vo.response;

import java.util.List;

/**
 * 评论分页结果。
 *
 * <p>评论是多级树：{@code total} 是顶层评论数，用于分页；
 * {@code allTotal} 是包含所有回复的总数，用于「评论 (x)」的展示。
 * 不能把两者混用，否则翻页页数会算错。
 */
public record CommentPageVO<T>(List<T> items,
                               long total,
                               long allTotal,
                               long page,
                               long size,
                               long pages,
                               boolean hasNext) {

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
        return new CommentPageVO<>(items, total, allTotal, page, size, pages, page < pages);
    }
}
