package com.myproject.entity.vo.response;

import java.util.List;

/**
 * 通用分页结果（帖子列表、收藏、通知、图书馆等都用它）。
 *
 * <p>用 record 而不是普通类，保证序列化出来的字段顺序稳定、构造后不可变。
 *
 * <p>职责与位置：实体层 vo.response 的「传输信封」，被几乎所有分页接口复用
 * （帖子列表、我的收藏、消息列表、教务通知、图书馆资源、管理端各列表），
 * 由各 Service 调 {@link #of} 组装后包进 {@code RestBean} 返回。
 * <p>设计要点：字段全部用 {@code long} 而不是 {@code int}，因为总条数来自 MyBatis-Plus 的
 * {@code count(*)}，大表下 int 可能溢出；{@code hasNext} 由服务端算好，
 * 前端无限滚动只认这一个布尔值，不必自己比较 page 与 pages（两处算法容易不一致）。
 * <p>已知坑：这里没有「是否有上一页」，前端靠 {@code page > 1} 判断；
 * 分页参数非法（page/size ≤ 0）由 Controller 兜底修正，本类不做校验，
 * 所以拿到手的 {@code page} 可能与请求值不同，回写 URL 时应以返回值里的为准。
 */
public record PageVO<T>(
        /** 当前页数据：空结果时是空 List 而不是 null，前端可直接遍历不用判空 */
        List<T> items,
        /** 总条数（满足筛选条件的全部记录数，不是本页条数）；长整型避免大表溢出 */
        long total,
        /** 当前页码，从 1 开始；与请求值可能不同（非法值被 Controller 修正过） */
        long page,
        /** 每页条数，同样以返回值里的为准 */
        long size,
        /** 总页数，由 Service 传入（MyBatis-Plus 的 pages），total=0 时为 0 */
        long pages,
        /** 是否还有下一页：{@code page < pages} 的结果，前端无限滚动的停止条件 */
        boolean hasNext
) {
    /**
     * 由分页参数组装结果，{@code hasNext} 按「当前页 < 总页数」推出，避免前端自己算错。
     *
     * <p>为什么不直接 new：hasNext 这个派生字段若让每个调用方各写一遍，
     * 迟早出现「用 page*size&lt;total 算」与「用 page&lt;pages 算」两种口径，
     * 边界情况（末页刚好整除）会给出相反的结论，所以统一收口到这个工厂方法。
     *
     * @param items 当前页数据，通常来自 {@code IPage#getRecords()}
     * @param total 总条数
     * @param page  当前页码（已修正过的合法值）
     * @param size  每页条数
     * @param pages 总页数
     * @return 组装好的分页结果
     */
    public static <T> PageVO<T> of(List<T> items, long total, long page, long size, long pages) {
        // 唯一一处计算 hasNext 的地方：末页时 page 与 pages 相等，结果为 false，前端据此显示「没有更多了」
        return new PageVO<>(items, total, page, size, pages, page < pages);
    }
}
