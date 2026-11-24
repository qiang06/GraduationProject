package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

import java.util.Map;

/**
 * 编辑帖子的请求体：与发帖基本一致，只多了一个必填的 {@code id}。
 *
 * <p>编辑后要清 {@code topic:preview:} 缓存，否则列表上的标题和摘要还是旧的（见坑 14）。
 */
@Data
public class UpdateTopicVO {
    /** 帖子 id */
    @NotNull
    @Min(1)
    Integer id;

    /** 标题，规则同发帖 */
    @NotBlank
    @Pattern(regexp = "^[a-zA-Z0-9\\u4e00-\\u9fa5\\s~!?,.\"'_+\\-、。！？～【】「」（）]+$")
    @Length(min = 1, max = 30)
    String title;

    /** 分类 id */
    @NotNull
    @Min(1)
    Integer type;

    /** 正文富文本 HTML，≤20000 字符 */
    @NotBlank
    @Length(min = 1, max = 20000)
    String content;

    /** 类型专属字段，同样要过 EXTRA_KEYS 白名单 */
    Map<String, Object> extra;
}
