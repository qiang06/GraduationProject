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
 *
 * <p>架构位置：{@code POST /api/user/change-password} 的入参，由 Controller 上 {@code @Validated} 触发校验，
 * 校验失败会被全局异常处理器转成 code=400 的 RestBean，不会被业务代码看到。
 *
 * <p>关键设计与坑：① 字段名带下划线非常规，但<b>不能改</b>：Jackson 按字段名绑定 JSON，
 * 改成 newPassword 会让前端现有的 {@code {password, new_password}} 请求体绑定不到、静默传 null；<br>
 * ② 这里没有 {@code @Pattern} 之类的复杂度约束：密码策略只在长度上限制，改策略要动这里 + 前端提示；<br>
 * ③ 原密码与库里的 BCrypt 摘要比对在校验之后才做，所以「原密码错误」是业务 400，不是参数校验失败。
 */
@Data
public class ChangePasswordVO {
    /** 原密码（明文，仅用于与库里的 BCrypt 摘要比对） */
    // @NotBlank 没有自定义 message：留着框架默认文案，避免与前端提示重复；缺字段时至少不会 500
    @NotBlank
    // 与原密码长度上限一致，避免有人用超长串刷 BCrypt 的 CPU
    @Length(min = 6, max = 20)
    String password;
    /** 新密码，6~20 位 */
    // 同样必须 @NotBlank：缺字段会走到 BCrypt 抛 NPE 变成 500，加上注解才能在入口变成可读的 400
    @NotBlank
    // 长度与注册时的密码规则保持一致，否则会出现「能改出一个注册不出来的密码」
    @Length(min = 6, max = 20)
    String new_password;
}
