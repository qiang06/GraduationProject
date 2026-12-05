package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 当前登录用户的基础信息（{@code GET /api/user/info}）。
 *
 * <p>含 {@code role}：前端登录后缓存它来判断管理端入口，
 * {@code IndexView}/{@code AdminView} 进来时会用本接口的返回值覆盖缓存（见坑 15）。
 *
 * <p>职责与位置：由 {@code AccountController#info} 用 {@code account.asViewObject(AccountVO.class)}
 * 从 {@code db_account} 实体反射拷贝而来，是「我是谁」这个问题的唯一来源：
 * 顶栏头像、用户名，以及管理端路由守卫读的 {@code role} 都取自它。
 * <p>关键设计：类里刻意没有 password / mute / banned 字段 —— {@code asViewObject} 只拷同名字段，
 * 缺字段就等于天然的脱敏白名单，比在每个响应处手写 set 更不容易漏。
 * <p>已知坑：{@code id} 是基本类型 int，只说明「一定有个数值」，不表示账号一定存在 ——
 * 这里没有判空兜底，若 {@code findAccountById} 返回 null，调用链在拷贝前就会抛空指针变成 500，
 * 正常流程靠过滤器的 userId 保证不会走到那一步。
 * <p>{@code registerTime} 是 {@code java.util.Date}，Jackson 默认序列化成时间戳，前端自己做格式化。
 */
@Data
public class AccountVO {
    /** 账号 id */
    // 出参里的 id 就是自己的主键，前端仅在少数地方（比如拼头像缓存键）需要，不要在 URL 中当权限凭据用
    int id;
    /** 用户名 */
    // 用户名可被用户自己修改，所以任何以它做标识的缓存都要有失效手段；登录时用户名和邮箱都能用
    String username;
    /** 绑定邮箱 */
    // 邮箱是找回密码的唯一途径，改它必须过验证码（ModifyEmailVO 那条链路）
    String email;
    /** 角色：user / admin */
    // 只可能是 user 或 admin 两个字面量；过滤器每次请求都按库里的 role 重建权限，所以这个值改了要刷新页面看效果
    String role;
    /** 头像路径（MinIO 相对路径） */
    // 形如 /avatar/<uuid>，前端拼接 BASE_URL + /images 才能取到图；为 null 时渲染默认头像
    String avatar;
    /** 注册时间 */
    // 用 java.util.Date 与实体类型保持一致，反射拷贝才能直接赋上；换成 LocalDateTime 会因类型不匹配被跳过
    Date registerTime;
}
