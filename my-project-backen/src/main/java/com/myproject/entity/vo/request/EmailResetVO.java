package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 密码重置表单实体
 */
@Data
public class EmailResetVO {
    /** 注册邮箱，用于定位账号 */
    @Email
    String email;
    /** 邮箱验证码，6 位（找回密码流程中已先经 {@code /api/auth/reset-confirm} 校验过） */
    @Length(max = 6, min = 6)
    String code;
    /** 新密码明文，6~20 位 */
    @Length(min = 6, max = 20)
    String password;
}
