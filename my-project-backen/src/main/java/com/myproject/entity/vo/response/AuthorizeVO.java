package com.myproject.entity.vo.response;

import com.myproject.entity.BaseData;
import lombok.Data;

/**
 * 登录成功返回体：JWT + 过期时间。
 *
 * <p>前端把 {@code token}/{@code role} 存进 localStorage（记住我）或 sessionStorage，
 * 后续请求放在 {@code Authorization: Bearer <token>} 头里。
 *
 * <p>职责与位置：只由 {@code SecurityConfiguration#onAuthenticationSuccess} 产出（它是 Spring Security 的
 * 登录成功处理器，不经过 Controller，所以这个类没有对应的接口方法）；回来的是
 * {@code RestBean.success(vo).asJsonString()}。前端 {@code net/index.js} 的 {@code login()} 拆出
 * {@code token/role} 落盘，管理端守卫靠缓存里的 role 判断。
 * <p>关键设计：{@code implements BaseData} 不是装饰 —— {@code Account#asViewObject(AuthorizeVO.class, ...)}
 * 的泛型上界要求目标类型实现 {@code BaseData}，去掉它编译就过不去；username/role 由反射按同名字段从
 * {@code Account} 拷来，token/expire 无法拷贝，靠 lambda 回调显式补。
 * <p>已知坑：① {@code expire} 是「解码自己刚签出来的 token 再取 expiresAt」，与真正有效期永远一致，
 * 但它只给前端展示用，别拿它当鉴权依据（服务端只认 token 本身和 Redis 黑名单）；
 * ② 这里返回的 role 是登录那一刻的快照，之后管理员改角色不会再通知前端，
 * 所以权限判断必须靠 {@code JwtAuthorizeFilter} 每次按库重建，前端缓存的 role 只用于渲染入口。
 */
@Data
public class AuthorizeVO implements BaseData {
    /** 用户名 */
    // 从 Account 同名拷贝；注意用户可能用邮箱登录，这里回的仍是库里的用户名而不是登录时输入的字符串
    String username;
    /** 角色：user / admin */
    // 与 db_account.role 同值；改角色后本字段不会变，前端要调 /api/user/info 的 syncRole() 覆盖缓存
    String role;
    /** JWT 字符串（HMAC256 签名，claims 含 id/name/authorities） */
    // 整串 token 交给前端存；服务端无状态，不保存任何会话记录，撤销只能靠 Redis 黑名单
    String token;
    /** 过期时间（可读字符串，仅供前端展示；真实过期时间在 JWT 里） */
    // 由 JWT.decode(token).getExpiresAt().toString() 生成，形如 Thu Jan 01 ... CST 2026，前端别按时间戳解析
    String expire;
}
