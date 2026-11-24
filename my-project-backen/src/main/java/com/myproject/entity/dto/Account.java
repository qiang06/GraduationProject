package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.myproject.entity.BaseData;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.Date;

/**
 * 账号表 {@code db_account}，登录、鉴权、作者信息都从这里取。
 *
 * <p>{@code role} 是权限的唯一真源：{@code JwtAuthorizeFilter} 每个已登录请求都会回查此字段重建
 * authorities，所以后台改角色/封禁会立即生效，不依赖 token 里签发的旧权限。
 */
@Data
@TableName("db_account")
@AllArgsConstructor
public class Account implements BaseData {
    /** 主键，自增；同时被其它表当作 uid 外键使用 */
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 登录名，注册后一般不改 */
    String username;
    /** BCrypt 加密后的密码摘要，绝不返回给前端 */
    String password;
    /** 邮箱，可用于登录和找回密码，全局唯一 */
    String email;
    /** 角色：{@code user} 普通用户，{@code admin} 管理员（同时拥有 user 权限） */
    String role;
    /** 头像在 MinIO 中的相对路径，前端拼 baseURL + /images 访问 */
    String avatar;
    /** 注册时间，管理端用户列表按此排序展示 */
    Date registerTime;
    /** 管理端禁言：不能发帖/评论 */
    boolean mute;
    /** 管理端封禁：不能登录 */
    boolean banned;
}
