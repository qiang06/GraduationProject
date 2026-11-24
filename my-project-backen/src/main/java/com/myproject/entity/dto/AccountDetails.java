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
 */
@Data
@TableName("db_account_details")
@NoArgsConstructor
@AllArgsConstructor
public class AccountDetails implements BaseData {
    /** 主键，等同 {@code db_account.id}（不是自增） */
    @TableId
    Integer id;

    /** 性别：0 男、1 女（前端用不同颜色图标区分） */
    int gender;
    /** 手机号 */
    String phone;
    /** QQ 号 */
    String qq;
    /** 微信号 */
    String wx;
    /** 个人简介；{@code desc} 是 MySQL 保留字，所以列名加反引号 */
    @TableField("`desc`")
    String desc;
}
