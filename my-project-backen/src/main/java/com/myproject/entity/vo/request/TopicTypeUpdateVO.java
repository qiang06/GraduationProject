package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 管理端修改分类的请求体。
 *
 * <p>刻意不含 {@code code}：分类标识被前端路由和后端匿名策略引用，创建后不允许改。
 */
@Data
public class TopicTypeUpdateVO {
    /** 分类 id */
    @NotNull
    @Min(1)
    Integer id;

    /** 分类名 */
    @NotBlank
    @Length(max = 20)
    String name;

    /** 分类简介 */
    @Length(max = 255)
    String desc;

    /** 标签颜色，#RRGGBB */
    @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "颜色必须是 #RRGGBB")
    String color;

    /** 该分类是否匿名展示 */
    Boolean anonymous;
}
