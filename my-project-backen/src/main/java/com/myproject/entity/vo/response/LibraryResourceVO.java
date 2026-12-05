package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 图书馆资源（列表与详情共用）。
 *
 * <p>详情接口会额外填上当前登录用户的 {@code progress}；
 * 列表接口不填，所以那里是 null。
 *
 * <p>职责与位置：实体层 vo.response，对应 DTO {@code entity/dto/LibraryResource}；
 * 列表由 {@code LibraryServiceImpl#listResources} 组装（只填书目字段），
 * 详情由 {@code #getResource} 组装并额外塞 {@code progress}，
 * 「继续阅读」卡片也是复用这个类（只带一本书 + 进度）。
 * <p>设计要点：书目可以只有外链（{@code url}），也可以由管理员上传 PDF/EPUB 做站内阅读
 * （{@code fileUrl} 非空）。前端据此决定显示「在线阅读」还是纯跳转，所以三个 file* 字段要么同时有值、
 * 要么同时为 null——由保存接口一起写入，不要在中间状态单独更新某一个。
 * <p>已知坑：{@code progress} 依赖请求方身份，同一个 rid 对不同用户结果不同，
 * 因此这里**不能整对象做缓存**；{@code fileUrl} 只是 MinIO 相对路径，
 * 前端必须走带登录鉴权的 {@code /api/campus/library/{id}/file}，不要直接拼 /images/ 路径（见坑 26）。
 */
@Data
public class LibraryResourceVO {
    /** 资源 id：站内阅读进度、文件流接口都用它做定位 */
    Integer id;
    /** 书名，列表与详情页标题 */
    String title;
    /** 作者 */
    String author;
    /** 分类，纯文本（如「文学」「计算机」），由管理员填写，前端按它做筛选 chips */
    String category;
    /** 封面图路径，形如 /cache/yyyyMMdd/xxx.png；走 /images/** 由 MinIO 读，可为空 */
    String cover;
    /** 内容简介，纯文本（不是 HTML），前端按段落直出，不做 v-html */
    String description;
    /** 外部链接（http/https）；保存时校验协议，避免 javascript: 之类的伪协议被当成跳转目标 */
    String url;
    /** MinIO 内的电子书路径，形如 /library/xxx.pdf；为空表示只提供外链 */
    String fileUrl;
    /** 电子书大小（字节）；与 fileUrl 同时写入，前端展示「2.0 MB」 */
    Long fileSize;
    /** 电子书类型：pdf / epub；阅读器按它分派 PDF.js 或 epub.js 两套渲染 */
    String fileType;
    /** 资源更新时间；由后端在保存时写，前端列表按它倒序或展示「最近更新」 */
    Date updateTime;
    /** 当前登录用户的阅读进度；没读过就是 null，列表接口恒为 null */
    Progress progress;

    /**
     * 阅读进度（内嵌结构）。
     *
     * <p>{@code page}/{@code totalPages} 是 EPUB 时代表 locations 位置数与当前位置，不是纸书页码；
     * {@code percent} 由服务端按 page/totalPages 算好再返回，前端直接展示。
     *
     * <p>为什么内嵌而不是独立 VO：进度永远跟着某一本书出现，前端不需要单独请求；
     * 做成 static 内部类还能被 {@code asViewObject} 以外的路径手动 new 出来填值，
     * 不必再走一次反射拷贝。
     */
    @Data
    public static class Progress {
        /** 当前页/位置：PDF 是真实页码，EPUB 是 locations 里的位置序号（从 1 开始） */
        Integer page;
        /** 总页数/总位置数；EPUB 首屏 locations 还没生成完时可能为 0，此时 percent 也按 0 处理 */
        Integer totalPages;
        /** 百分比 0~100，由服务端算好（page*100/totalPages），避免前端四舍五入方式不一致 */
        Integer percent;
        /** 进度最后更新时间；前端「继续阅读」卡片显示「上次读到第 x 页」时用 */
        Date updateTime;
    }
}
