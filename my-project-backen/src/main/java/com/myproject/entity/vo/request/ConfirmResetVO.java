package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Email;
import lombok.AllArgsConstructor;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 「找回密码」第二步的请求体：用邮箱 + 验证码确认身份。
 *
 * <p>只校验验证码是否正确/是否过期，并不改密码；通过后前端才展示新密码输入框。
 *
 * <p>架构位置：对应 {@code POST /api/auth/reset-confirm}，属于三步式找回流程的中间一步
 * （ask-code 发码 → reset-confirm 验码 → reset-password 改密）。数据库里没有对应表，
 * 验证码本身存在 Redis 的 {@code verify:email:data:} 键里，读出来比对即可。
 *
 * <p>关键设计与坑：① 这一步刻意<b>不</b>返回任何可用于改密的凭据 —— 第三步会用同样的 email+code 再验一次，
 * 所以中间步骤被跳过也不会绕过验证；<br>
 * ② 只有 {@code @Email} 没有 {@code @NotBlank}：空字符串在 Email 校验下也会失败，
 * 但 null 会被放行，真正的「缺邮箱」由 Service 判断后返回可读文案；<br>
 * ③ 验证码固定 6 位，用 {@code @Length(min=6,max=6)} 而不是 {@code @Pattern}，
 * 是为了让长度不匹配时提示统一，不必为「验证码格式」再维护一套正则。
 */
@Data
@AllArgsConstructor
public class ConfirmResetVO {
    /** 注册邮箱 */
    // 只做格式校验，不去查库里是否存在；「邮箱未注册」属于业务判断，放在 Service 里以免暴露账号是否存在
    @Email
    String email;
    /** 邮箱收到的 6 位验证码（Redis {@code verify:email:data:} 里的值） */
    // min 与 max 都写 6：少一位或多一位都直接挡在参数校验层，不浪费一次 Redis 查询
    @Length(max = 6, min = 6)
    String code;
}
