package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 管理端用户列表项；不包含密码。
 *
 * <p>职责与位置：{@code GET /api/admin/user/list} 的分页元素类型，由
 * {@code AccountAdminController#list} 返回、{@code AccountServiceImpl#listUsers} 组装；
 * 前端 {@code AdminUser.vue} 用它渲染表格，开关（角色/禁言/封禁）改完走 {@code POST /api/admin/user/save}。
 * <p>关键设计：这是「审核视角」的快照，故意比用户自己的 {@code AccountVO} 多出 mute/banned 与真实邮箱，
 * 也不套 {@code db_account_privacy} 的字段级开关 —— 管理员要做封禁判断，必须先看到真实信息。
 * 因此本 VO 只允许出现在 {@code /api/admin/**} 这条需要 ROLE_admin 的链路上，挪到普通接口就是越权泄露。
 * <p>已知坑：列表里的 role/mute/banned 是「查询那一刻」的值，管理员连续操作两个人时前端要重新拉列表，
 * 否则看到的还是旧状态；另外列表按注册时间倒序，翻页期间有新注册会把数据挤到下一页。
 */
@Data
public class AdminUserVO {
    /** 账号 id */
    // 用包装类型 Integer 而非 int：分页结果里一旦出现 null（比如数据库列允许空），不会整表反序列化失败
    Integer id;
    /** 用户名 */
    // 管理端显示的是真实用户名，不做脱敏；关键字搜索同时匹配用户名和邮箱（Service 里是 or 条件）
    String username;
    /** 绑定邮箱 */
    // 邮箱列出便于管理员核对账号归属；这个 VO 只给 ROLE_admin 看，所以不套用户自己的隐私开关
    String email;
    /** 角色：user / admin */
    // 只可能是 user / admin；前端据此渲染下拉，改完立刻写库，用户不用重新登录（过滤器每次按库里的 role 重建权限）
    String role;
    /** 头像路径 */
    String avatar;
    /** 注册时间 */
    // java.util.Date 与实体一致才能被 asViewObject 反射拷上；序列化后是时间戳，由前端格式化
    Date registerTime;
    /** 是否禁言：禁言后仍能登录浏览，但发帖/评论等写操作返回 400 */
    // 基本类型，与实体字段同名同类型；禁言是「只读模式」，比封禁温和，用于临时处置
    boolean mute;
    /** 是否封禁：登录直接被 403，已登录的会话下一个请求也会被 JwtAuthorizeFilter 拦下 */
    // 封禁是账号级冻结：写操作和读操作一起失效，比禁言更重；管理员不能封禁自己
    boolean banned;
}
