package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 隐私开关的读取结果（安全设置页的勾选状态）。
 *
 * <p>true = 对他人可见，false = 隐藏。注意这里没有 {@code emial} 那个历史拼写字段。
 */
@Data
public class AccountPrivacyVO {
    /** 手机号是否公开 */
    boolean phone;
    /** 邮箱是否公开 */
    boolean email;
    /** 微信是否公开 */
    boolean wx;
    /** QQ 是否公开 */
    boolean qq;
    /** 性别是否公开 */
    boolean gender;
}
