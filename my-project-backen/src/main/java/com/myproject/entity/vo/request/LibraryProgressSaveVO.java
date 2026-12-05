package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 保存在线阅读进度的请求体。
 *
 * <p>前端翻页后防抖 1 秒再提交；服务端按 {@code (uid, rid)} 做 upsert，
 * 并且不信任前端传来的 percent，而是按 page/totalPages 重算后落库。
 *
 * <p>职责与位置：{@code POST /api/campus/library/progress} 的请求体，由
 * {@code CampusController} 接收、{@code LibraryServiceImpl#saveProgress} 消费；
 * uid 不在这里 —— 它来自 JWT 滤器写进 request 属性的登录用户，避免前端伪造别人的进度。
 * <p>设计要点：三个字段都用包装类型 Integer 而不是 int，因为 {@code @NotNull} 只能作用在包装类型上；
 * 用 int 的话前端漏传会被默认成 0，再被 {@code @Min(1)} 拦成「必须大于等于 1」，提示容易误导。
 * <p>已知坑：totalPages 允许 0（EPUB 的 locations 是异步算出来的，首屏还没算完就翻页会传来 0），
 * 所以 Service 里先把 totalPages 夹到「至少 1」（{@code Math.max(totalPages, 1)}）再算百分比，避免除零。
 */
@Data
public class LibraryProgressSaveVO {
    /** 资源 id */
    @NotNull
    @Min(1)
    // 资源 id 也校验下界：@NotNull 只挡 null，传 0 或负数会在按 id 查库时白跑一次
    Integer rid;

    /** 当前页码（PDF 页码，或 EPUB 的 locations 位置索引） */
    @NotNull
    @Min(1)
    // 页码从 1 开始（PDF 没有第 0 页）；越界到大于总页数的情况在 Service 里夹回上界，前端不用自己保证
    Integer page;

    /** 总页数/总位置数；EPUB 首屏可能还没算出 locations，所以允许 0 */
    @NotNull
    @Min(0)
    @Max(100000)
    // 上限 10 万是防御值：EPUB locations 一般几千，给足余量又能挡住异常大的整数导致 percent 计算失真
    Integer totalPages;
}
