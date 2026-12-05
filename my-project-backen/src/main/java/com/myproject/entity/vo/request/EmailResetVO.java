package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 密码重置表单实体
 *
 * <p>职责与位置：找回密码最后一步 {@code POST /api/auth/reset-password} 的请求体，
 * 与 {@link ConfirmResetVO}（只带 email + code，用于第二步校验）区分开。
 * <p>为什么第三步还要再带一次验证码：找回密码是「发码 -> 验码 -> 改密」三段，
 * 第三步独立成请求，不能依赖上一步的会话状态（前端只是把校验通过的邮箱留在页面上），
 * 所以服务端必须重新比对 Redis 里的验证码，防止有人跳过第二步直接打这个接口改别人的密码。
 * <p>已知坑：{@code password} 与 {@code code} 都是字符串，缺字段时会拿到 null，
 * 长度注解对 null 放行，因此「密码为空」的兜底在 Service 里判，不在这里。
 */
@Data
public class EmailResetVO {
    /** 注册邮箱，用于定位账号 */
    @Email
    // 邮箱在这里是「账号主键的替代物」：Service 用 UPDATE ... WHERE email = ? 直接改密码，不先查账号是否存在（少一次查询，也不泄露账号是否注册）
    String email;
    /** 邮箱验证码，6 位（找回密码流程中已先经 {@code /api/auth/reset-confirm} 校验过） */
    @Length(max = 6, min = 6)
    // 长度 6 位先做形状校验，真正比对 Redis 的 verify:email:data:<email> 在 Service 里做，且成功后立即删除 key
    String code;
    /** 新密码明文，6~20 位 */
    @Length(min = 6, max = 20)
    // 重置时不做「新旧密码是否相同」的校验：允许改回原密码，少一次无用报错
    String password;
}
