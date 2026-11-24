package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 当前登录用户的基础信息（{@code GET /api/user/info}）。
 *
 * <p>含 {@code role}：前端登录后缓存它来判断管理端入口，
 * {@code IndexView}/{@code AdminView} 进来时会用本接口的返回值覆盖缓存（见坑 15）。
 */
@Data
public class AccountVO {
    /** 账号 id */
    int id;
    /** 用户名 */
    String username;
    /** 绑定邮箱 */
    String email;
    /** 角色：user / admin */
    String role;
    /** 头像路径（MinIO 相对路径） */
    String avatar;
    /** 注册时间 */
    Date registerTime;
}
