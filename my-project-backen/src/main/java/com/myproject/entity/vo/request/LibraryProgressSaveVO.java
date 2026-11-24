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
 */
@Data
public class LibraryProgressSaveVO {
    /** 资源 id */
    @NotNull
    @Min(1)
    Integer rid;

    /** 当前页码（PDF 页码，或 EPUB 的 locations 位置索引） */
    @NotNull
    @Min(1)
    Integer page;

    /** 总页数/总位置数；EPUB 首屏可能还没算出 locations，所以允许 0 */
    @NotNull
    @Min(0)
    @Max(100000)
    Integer totalPages;
}
