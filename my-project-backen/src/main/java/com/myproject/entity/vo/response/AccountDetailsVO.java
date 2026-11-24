package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 个人资料展示 VO，按同名字段从 {@code AccountDetails} 反射拷贝。
 *
 * <p>字段为 null 表示「用户没填」或「隐私开关关掉了」，前端统一显示占位文案，
 * 后端不会额外说明是哪种原因（避免泄露隐私开关状态）。
 */
@Data
public class AccountDetailsVO {
    /** 性别：0 男、1 女 */
    int gender;
    /** 手机号 */
    String phone;
    /** QQ 号 */
    String qq;
    /** 微信号 */
    String wx;
    /** 个人简介 */
    String desc;
}
