package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/** 管理端用户列表项；不包含密码 */
@Data
public class AdminUserVO {
    /** 账号 id */
    Integer id;
    /** 用户名 */
    String username;
    /** 绑定邮箱 */
    String email;
    /** 角色：user / admin */
    String role;
    /** 头像路径 */
    String avatar;
    /** 注册时间 */
    Date registerTime;
    /** 是否禁言：禁言后仍能登录浏览，但发帖/评论等写操作返回 400 */
    boolean mute;
    /** 是否封禁：登录直接被 403，已登录的会话下一个请求也会被 JwtAuthorizeFilter 拦下 */
    boolean banned;
}
