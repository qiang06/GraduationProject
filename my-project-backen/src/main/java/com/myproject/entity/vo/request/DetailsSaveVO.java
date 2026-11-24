package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 保存个人资料（用户名 + 性别 + 联系方式 + 简介）的请求体。
 *
 * <p>「资料内容」和「隐私开关」是两个接口：这里只改内容，
 * 是否公开由 {@link PrivacySaveVO} 单独控制。
 */
@Data
public class DetailsSaveVO {
    /**
     * 用户名：1~10 字，只允许中英文和数字。
     *
     * <p>必须必填：saveAccountDetails 会无条件 UPDATE username，缺省值为 null 会把用户名抹掉。
     */
    @NotBlank
    @Pattern(regexp = "^[a-zA-Z0-9\\u4e00-\\u9fa5]+$")
    @Length(min = 1, max = 10)
    String username;
    /** 性别：0 男、1 女 */
    @Min(0)
    @Max(1)
    int gender;
    /** 手机号：大陆 11 位，留空表示不填 */
    @Pattern(regexp = "^1[3-9]\\d{9}$")
    @Length(max = 11)
    String phone;
    /** QQ 号 */
    @Length(max = 13)
    String qq;
    /** 微信号 */
    @Length(max = 20)
    String wx;
    /** 个人简介，≤200 字；列名是 MySQL 保留字，实体上加了反引号 */
    @Length(max = 200)
    String desc;


}
