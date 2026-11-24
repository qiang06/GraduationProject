package com.myproject.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 修改密码请求体。
 *
 * <p>两个字段都必须 {@code @NotBlank}：缺少时 BCrypt 会抛
 * {@code rawPassword cannot be null}，接口会变成 500 而不是可读的 400 提示。
 * {@code new_password} 用下划线命名，是为了和前端表单字段保持一致。
 */
@Data
public class ChangePasswordVO {
    /** 原密码（明文，仅用于与库里的 BCrypt 摘要比对） */
    @NotBlank
    @Length(min = 6, max = 20)
    String password;
    /** 新密码，6~20 位 */
    @NotBlank
    @Length(min = 6, max = 20)
    String new_password;
}
