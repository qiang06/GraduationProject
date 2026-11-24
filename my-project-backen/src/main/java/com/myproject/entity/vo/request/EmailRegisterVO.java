package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 用户注册表单信息
 */
@Data
public class EmailRegisterVO {
    /** 注册邮箱，也是收验证码的地址 */
    @Email
    String email;
    /** 邮箱验证码，固定 6 位（Redis {@code verify:email:data:<email>} 里存的就是它） */
    @Length(max = 6, min = 6)
    String code;
    /** 用户名：1~10 字，只允许中英文和数字，需全局唯一 */
    @Pattern(regexp = "^[a-zA-Z0-9\\u4e00-\\u9fa5]+$")
    @Length(min = 1, max = 10)
    String username;
    /** 密码明文，6~20 位，入库前由 BCrypt 加密 */
    @Length(min = 6, max = 20)
    String password;
}
