package com.myproject.entity.vo.response;

import com.myproject.entity.BaseData;
import lombok.Data;

/**
 * 登录成功返回体：JWT + 过期时间。
 *
 * <p>前端把 {@code token}/{@code role} 存进 localStorage（记住我）或 sessionStorage，
 * 后续请求放在 {@code Authorization: Bearer <token>} 头里。
 */
@Data
public class AuthorizeVO implements BaseData {
    /** 用户名 */
    String username;
    /** 角色：user / admin */
    String role;
    /** JWT 字符串（HMAC256 签名，claims 含 id/name/authorities） */
    String token;
    /** 过期时间（可读字符串，仅供前端展示；真实过期时间在 JWT 里） */
    String expire;
}
