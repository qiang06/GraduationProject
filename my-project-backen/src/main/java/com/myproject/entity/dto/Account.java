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
 *
 * <p>字段名与列名靠 MyBatis-Plus 的驼峰映射自动对齐（{@code registerTime} → {@code register_time}），
 * 所以本类只有必须干预的地方才写 {@code @TableField}。
 * <p>两个构造来源：{@code @Data} 在没有必填字段时会生成无参构造（MyBatis 反射建实例用它），
 * {@code @AllArgsConstructor} 则给测试和手动组装用。
 */
@Data
@TableName("db_account")
@AllArgsConstructor
public class Account implements BaseData {
    /** 主键，自增；同时被其它表当作 uid 外键使用 */
    // 显式声明 IdType.AUTO：库里是 AUTO_INCREMENT，不写的话 MyBatis-Plus 默认按雪花算法生成 id
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 登录名，注册后一般不改 */
    // 与 email 一起参与登录：AccountMapper.findAccountByNameOrEmail 用 OR 匹配这两列
    String username;
    /** BCrypt 加密后的密码摘要，绝不返回给前端 */
    // 只在 Spring Security 校验时比对；任何 VO 都不要声明同名字段，否则会被 BaseData 反射拷出去
    String password;
    /** 邮箱，可用于登录和找回密码，全局唯一 */
    // 唯一性由库里索引保证，插入前 Service 还会再查一次给出中文提示
    String email;
    /** 角色：{@code user} 普通用户，{@code admin} 管理员（同时拥有 user 权限） */
    // 存字符串而不是数字：JwtAuthorizeFilter 直接拼成 ROLE_ 前缀，避免维护一份枚举映射
    String role;
    /** 头像在 MinIO 中的相对路径，前端拼 baseURL + /images 访问 */
    // 允许为空：未上传头像时前端回落到默认图
    String avatar;
    /** 注册时间，管理端用户列表按此排序展示 */
    // 库里的 datetime；JDBC 按 serverTimezone=Asia/Shanghai 解释，所以与本地时间一致
    Date registerTime;
    /** 管理端禁言：不能发帖/评论 */
    // 对应 TINYINT(1)，只做「写操作前检查」，不影响登录
    boolean mute;
    /** 管理端封禁：不能登录 */
    // 对应 TINYINT(1)；登录时 403，已登录的旧 token 也会在 JwtAuthorizeFilter 里被拦下
    boolean banned;
}
