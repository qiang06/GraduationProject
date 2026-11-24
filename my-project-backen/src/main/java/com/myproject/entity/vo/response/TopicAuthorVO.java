package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 帖子作者信息，按 db_account_privacy 过滤后再下发。
 * 为 null 的字段表示「对方设置为隐藏」或「未填写」，前端统一显示为未填写。
 */
@Data
public class TopicAuthorVO {
    /** 作者账号 id */
    Integer id;
    /** 用户名 */
    String username;
    /** 头像路径 */
    String avatar;
    /** 邮箱（受隐私开关控制） */
    String email;
    /** 性别：0 男、1 女（受隐私开关控制） */
    Integer gender;
    /** 手机号（受隐私开关控制） */
    String phone;
    /** QQ（受隐私开关控制） */
    String qq;
    /** 微信（受隐私开关控制） */
    String wx;
    /** 个人简介（受隐私开关控制） */
    String desc;
}
