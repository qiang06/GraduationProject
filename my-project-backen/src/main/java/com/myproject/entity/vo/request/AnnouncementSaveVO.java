package com.myproject.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 管理端保存论坛公告的请求体。
 *
 * <p>公告是单行配置（id 固定 1），保存即覆盖；正文是富文本 HTML，
 * 入库存 sanitize 后的结果，判空按纯文本算（只有空标签也算空）。
 */
@Data
public class AnnouncementSaveVO {
    /** 公告标题，≤50 字 */
    @NotBlank(message = "公告标题不能为空")
    @Length(max = 50)
    String title;

    /** 公告正文富文本 HTML，≤20000 字符，入库前经 ContentSanitizer 白名单过滤 */
    @NotBlank(message = "公告内容不能为空")
    @Length(max = 20000)
    String content;
}
