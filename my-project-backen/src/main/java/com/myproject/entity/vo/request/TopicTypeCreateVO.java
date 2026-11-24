package com.myproject.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 管理端新建分类的请求体。
 *
 * <p>{@code code} 只在新建时提交，创建后不可修改（改名/改色走 {@link TopicTypeUpdateVO}），
 * 因为前端路由和后端匿名策略都依赖它。
 */
@Data
public class TopicTypeCreateVO {
    /** 稳定标识，前端路由/后端策略都用它，创建后不再修改 */
    @NotBlank
    @Pattern(regexp = "^[a-z0-9_]{2,32}$", message = "code 只能是小写字母、数字、下划线")
    String code;

    /** 分类名，≤20 字 */
    @NotBlank
    @Length(max = 20)
    String name;

    /** 分类简介，显示在列表页标题下 */
    @Length(max = 255)
    String desc;

    /** 标签颜色，#RRGGBB */
    @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "颜色必须是 #RRGGBB")
    String color;

    /** 该分类是否匿名展示（表白墙为 true） */
    Boolean anonymous;
}
