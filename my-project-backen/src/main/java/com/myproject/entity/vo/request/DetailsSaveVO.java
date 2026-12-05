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
 *
 * <p>职责与位置：位于实体层的 vo.request（请求视图对象），由
 * {@code AccountController#saveDetails} 以 {@code @RequestBody @Valid} 接收，
 * 校验通过后整包交给 {@code AccountDetailsService} 写库。
 * <p>设计要点：所有约束都用「注解声明 + 全局异常处理器」实现，Controller 里不写 if 判空，
 * 校验失败由 {@code ValidationController} 统一转成 400 与逐字段的中文提示。
 * <p>已知坑：{@code username} 与登录名是同一列，改这里等于改登录名；
 * 另外 {@code desc} 对应的数据库列是 MySQL 保留字，实体侧必须加反引号，否则 INSERT 直接语法错误。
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
    // 用户名靠下面的正则白名单收口：中英文/数字之外（空格、表情、标点）一律拒绝，避免脏名字污染列表与 @ 提及
    String username;
    /** 性别：0 男、1 女 */
    @Min(0)
    @Max(1)
    // 用 int 而不是 Integer：前端不传时默认 0（男），不会出现 null 拆箱异常；取值区间由 @Min/@Max 双向卡死
    int gender;
    /** 手机号：大陆 11 位，留空表示不填 */
    @Pattern(regexp = "^1[3-9]\\d{9}$")
    @Length(max = 11)
    // 手机号是可选字段：@Pattern 对 null 放行、对空串不匹配，所以前端「清空手机号」必须传 null 而不是 ""
    String phone;
    /** QQ 号 */
    @Length(max = 13)
    // 只限长度不限格式：QQ 号有 5~11 位等多种历史写法，卡太死会把老账号的资料存不进去
    String qq;
    /** 微信号 */
    @Length(max = 20)
    // 微信号上限 20 字符是微信官方规则；同样不校验字符集，允许用户填带下划线、英文的原始 ID
    String wx;
    /** 个人简介，≤200 字；列名是 MySQL 保留字，实体上加了反引号 */
    @Length(max = 200)
    // 简介按字符数限长（不是字节），中文 200 字在 utf8mb4 下约 800 字节，远小于 TEXT 列上限，不会被截断
    String desc;


}
