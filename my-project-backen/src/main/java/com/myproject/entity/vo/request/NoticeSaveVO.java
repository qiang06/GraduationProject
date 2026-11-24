package com.myproject.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 管理端新增/修改教务通知的请求体。
 *
 * <p>正文是富文本 HTML（≤50000 字符），入库前统一 sanitize；
 * {@code top} 用包装类型 {@code Boolean} + {@code @NotNull}，这样才能区分「没传」和「传了 false」。
 */
@Data
public class NoticeSaveVO {
    /** 通知 id：null = 新增，非 null = 修改 */
    Integer id;

    /** 标题 */
    @NotBlank
    @Length(max = 120)
    String title;

    /** 分类，如「教务」「考试」「活动」 */
    @NotBlank
    @Length(max = 20)
    String category;

    /** 正文富文本 HTML */
    @NotBlank
    @Length(max = 50000)
    String content;

    /** 是否置顶 */
    @NotNull
    Boolean top;

    /** 发布单位，如「教务处」 */
    @Length(max = 50)
    String publisher;
}
