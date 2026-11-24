package com.myproject.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 管理端新增/修改图书馆资源的请求体。
 *
 * <p>{@code id} 为空表示新增；{@code url}（外链）与 {@code fileUrl}（站内阅读文件）
 * 至少有一个才有意义，这条业务规则由 Service 判断。
 */
@Data
public class LibrarySaveVO {
    /** 资源 id：null = 新增 */
    Integer id;

    /** 书名 */
    @NotBlank
    @Length(max = 120)
    String title;

    /** 作者 */
    @Length(max = 80)
    String author;

    /** 分类：专业 / 文学 / 考试 / 其他 */
    @NotBlank
    @Length(max = 20)
    String category;

    /** 封面图路径（由 /api/image/cache 上传得到） */
    @Length(max = 255)
    String cover;

    /** 内容简介，纯文本 */
    @Length(max = 2000)
    String description;

    /** 外部链接，Service 会再校验协议只允许 http/https，防止 javascript: 伪协议 */
    @Length(max = 500)
    String url;

    /** 由 /api/admin/campus/library/file 上传接口返回，不接受任意 URL */
    @Length(max = 255)
    String fileUrl;

    /** 文件字节数，与 fileUrl 一起保存，详情页展示大小 */
    Long fileSize;

    /** 文件类型：pdf / epub，决定前端用 PDF.js 还是 epub.js */
    @Length(max = 16)
    String fileType;
}
