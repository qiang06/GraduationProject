package com.myproject.entity.vo.response;

import java.util.List;

/**
 * 通用分页结果（帖子列表、收藏、通知、图书馆等都用它）。
 *
 * <p>用 record 而不是普通类，保证序列化出来的字段顺序稳定、构造后不可变。
 */
public record PageVO<T>(
        /** 当前页数据 */
        List<T> items,
        /** 总条数 */
        long total,
        /** 当前页码，从 1 开始 */
        long page,
        /** 每页条数 */
        long size,
        /** 总页数 */
        long pages,
        /** 是否还有下一页 */
        boolean hasNext
) {
    /**
     * 由分页参数组装结果，{@code hasNext} 按「当前页 < 总页数」推出，避免前端自己算错。
     */
    public static <T> PageVO<T> of(List<T> items, long total, long page, long size, long pages) {
        return new PageVO<>(items, total, page, size, pages, page < pages);
    }
}
