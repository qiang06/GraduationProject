package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Email;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 修改绑定邮箱的请求体：新邮箱 + 发到新邮箱的验证码。
 *
 * <p>邮箱也是登录凭据之一，所以必须先用验证码证明「这个邮箱确实归我」。
 *
 * <p>职责与位置：{@code POST /api/user/modify-email} 的请求体，由 {@code AccountController} 接收、
 * {@code AccountServiceImpl#modifyEmail} 消费；当前用户 id 不在报文里，取自 JWT 解析出的登录态。
 * <p>关键设计：验证码是发给「新邮箱」的（{@code type=modify}），天然起到双向校验作用 ——
 * 攻击者若只拿到旧密码，也改不了绑定邮箱，因为收不到新邮箱里的码。
 * <p>已知坑：改完邮箱等于改了登录名之一，Service 里先查「新邮箱是否已被别人占用」并放行
 * 「改绑成自己当前邮箱」的幂等提交；两步之间存在并发窗口，真撞到唯一索引时仍会冒成 500 而不是可读的 400。
 */
@Data
public class ModifyEmailVO {
    /** 新邮箱 */
    @Email
    // 只做 RFC 形状校验；唯一性与「是否与自己当前邮箱相同」的判断都在 Service 里，需要查库
    String email;
    /** 发到新邮箱的 6 位验证码 */
    @Length(max = 6, min = 6)
    // 长度定死 6 位，配合 Redis verify:email:data:<新邮箱> 的键值比对；校验成功后 key 立即删除，防重放
    String code;
}
