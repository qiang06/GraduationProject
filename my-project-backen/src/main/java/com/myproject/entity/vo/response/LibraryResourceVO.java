package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 图书馆资源（列表与详情共用）。
 *
 * <p>详情接口会额外填上当前登录用户的 {@code progress}；
 * 列表接口不填，所以那里是 null。
 */
@Data
public class LibraryResourceVO {
    /** 资源 id */
    Integer id;
    /** 书名 */
    String title;
    /** 作者 */
    String author;
    /** 分类 */
    String category;
    /** 封面图路径 */
    String cover;
    /** 内容简介 */
    String description;
    /** 外部链接（http/https） */
    String url;
    /** MinIO 内的电子书路径，形如 /library/xxx.pdf；为空表示只提供外链 */
    String fileUrl;
    /** 电子书大小（字节） */
    Long fileSize;
    /** 电子书类型：pdf / epub */
    String fileType;
    /** 资源更新时间 */
    Date updateTime;
    /** 当前登录用户的阅读进度；没读过就是 null */
    Progress progress;

    /**
     * 阅读进度（内嵌结构）。
     *
     * <p>{@code page}/{@code totalPages} 是 EPUB 时代表 locations 位置数与当前位置，不是纸书页码；
     * {@code percent} 由服务端按 page/totalPages 算好再返回，前端直接展示。
     */
    @Data
    public static class Progress {
        /** 当前页/位置 */
        Integer page;
        /** 总页数/总位置数（EPUB 首屏可能为 0） */
        Integer totalPages;
        /** 百分比 0~100 */
        Integer percent;
        /** 进度最后更新时间 */
        Date updateTime;
    }
}
