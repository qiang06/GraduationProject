package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Email;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 修改绑定邮箱的请求体：新邮箱 + 发到新邮箱的验证码。
 *
 * <p>邮箱也是登录凭据之一，所以必须先用验证码证明「这个邮箱确实归我」。
 */
@Data
public class ModifyEmailVO {
    /** 新邮箱 */
    @Email
    String email;
    /** 发到新邮箱的 6 位验证码 */
    @Length(max = 6, min = 6)
    String code;
}
