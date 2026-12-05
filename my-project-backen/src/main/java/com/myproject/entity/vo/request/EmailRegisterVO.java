package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 用户注册表单信息
 *
 * <p>职责与位置：注册接口 {@code POST /api/auth/register} 的请求体，位于 vo.request 包，
 * 只在「表单 -> Service」这一跳里存在，不落库（落库的是 Account + AccountDetails 两个实体）。
 * <p>关键设计：验证码与邮箱在这里只做「格式」校验，是否过期、是否与 Redis 中一致由
 * {@code AuthorizeService} 在业务层比对，因为格式对但码错的场景必须返回业务提示而不是 400 参数异常。
 * <p>安全坑：{@code password} 是明文传输的（HTTPS 由部署层保证），并且这里不能加 {@code @NotBlank} 之外
 * 的复杂度规则，否则老前端提交的弱密码会在注册这一步直接失败；密码哈希只在 AccountService 里做一次。
 */
@Data
public class EmailRegisterVO {
    /** 注册邮箱，也是收验证码的地址 */
    @Email
    // 只校验 RFC 形状，不做「是否已注册」判断：唯一性靠 db_account.email 的唯一索引，冲突时业务层转成 400 提示
    String email;
    /** 邮箱验证码，固定 6 位（Redis {@code verify:email:data:<email>} 里存的就是它） */
    @Length(max = 6, min = 6)
    // 长度定死 6 位是有意的：先挡掉明显的脏输入，避免拿超长串去撞 Redis key
    String code;
    /** 用户名：1~10 字，只允许中英文和数字，需全局唯一 */
    @Pattern(regexp = "^[a-zA-Z0-9\\u4e00-\\u9fa5]+$")
    @Length(min = 1, max = 10)
    // 用户名同时是登录名，白名单里排除空格与标点，防止出现「前后带空格」导致登录时怎么输都不对
    String username;
    /** 密码明文，6~20 位，入库前由 BCrypt 加密 */
    @Length(min = 6, max = 20)
    // 上限 20 是防止有人拿超长串做 BCrypt 的 CPU 消耗攻击（哈希开销随输入线性上升）
    String password;
}
