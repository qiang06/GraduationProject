package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

import java.util.Map;

/**
 * 发帖请求体。
 *
 * <p>标题用白名单正则拦住纯符号/emoji 标题；正文是富文本 HTML，
 * 真正的 XSS 清洗在 Service 里由 {@code ContentSanitizer} 完成，不依赖前端。
 */
@Data
public class CreateTopicVO {
    /** 标题：1~30 字，只允许中英文、数字与常见标点 */
    @NotBlank
    @Pattern(regexp = "^[a-zA-Z0-9\\u4e00-\\u9fa5\\s~!?,.\"'_+\\-、。！？～【】「」（）]+$")
    @Length(min = 1, max = 30)
    String title;

    /** 分类 id（{@code db_topic_type.id}） */
    @NotNull
    @Min(1)
    Integer type;

    /** 正文富文本 HTML，≤20000 字符 */
    @NotBlank
    @Length(min = 1, max = 20000)
    String content;

    /** 类型专属字段，按分类白名单过滤后存进 db_topic.extra */
    Map<String, Object> extra;
}
