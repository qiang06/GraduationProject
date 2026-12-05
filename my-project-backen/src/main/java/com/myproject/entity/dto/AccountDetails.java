package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.myproject.entity.BaseData;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;


/**
 * 用户资料表 {@code db_account_details}，与 {@link Account} 一对一，主键就是账号 id。
 *
 * <p>这里的字段多为联系方式，展示时会按 {@link AccountPrivacy} 的开关逐项过滤，
 * 被隐藏的项在 VO 里置为 {@code null}，前端统一显示「已隐藏或未填写」。
 *
 * <p>为什么主键不自增：资料行是在注册时用账号 id 一起插入的，两边必须同号，
 * 自增会生成一个与账号无关的 id，之后按 uid 就查不到资料。
 * <p>{@code @NoArgsConstructor} 是必须的：MyBatis 反射建实例、以及「只填了部分字段」的新用户
 * 都要靠无参构造再 set（AGENTS.md 坑 6：源和目标都要有无参构造）。
 */
@Data
@TableName("db_account_details")
@NoArgsConstructor
@AllArgsConstructor
public class AccountDetails implements BaseData {
    /** 主键，等同 {@code db_account.id}（不是自增） */
    // 不写 IdType.AUTO：插入时手工带上账号 id，MyBatis-Plus 才不会自己生成
    @TableId
    Integer id;

    /** 性别：0 男、1 女（前端用不同颜色图标区分） */
    // 用 int 而不是包装类型：库里 NOT NULL DEFAULT 0，省掉判空；未设置时默认就是「男」
    int gender;
    /** 手机号 */
    // 明文存库（毕设规模可接受），展示时受 db_account_privacy.phone 控制
    String phone;
    /** QQ 号 */
    // 同上，受 privacy.qq 控制
    String qq;
    /** 微信号 */
    // 同上，受 privacy.wx 控制
    String wx;
    /** 个人简介；{@code desc} 是 MySQL 保留字，所以列名加反引号 */
    // 反引号只出现在 @TableField 里，Java 字段名仍是 desc；漏掉反引号会直接 SQL 语法错误
    @TableField("`desc`")
    String desc;
}
