package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Email;
import lombok.AllArgsConstructor;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 「找回密码」第二步的请求体：用邮箱 + 验证码确认身份。
 *
 * <p>只校验验证码是否正确/是否过期，并不改密码；通过后前端才展示新密码输入框。
 */
@Data
@AllArgsConstructor
public class ConfirmResetVO {
    /** 注册邮箱 */
    @Email
    String email;
    /** 邮箱收到的 6 位验证码（Redis {@code verify:email:data:} 里的值） */
    @Length(max = 6, min = 6)
    String code;
}
