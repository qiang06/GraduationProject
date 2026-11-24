package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * 单项隐私开关的保存请求体：前端每勾选一次就单独提交一项。
 *
 * <p>{@code status} 语义是「是否公开」，true 公开、false 隐藏。
 * 正则里同时保留了 {@code email} 和 {@code emial}：后者是历史拼写错误，兼容旧前端；
 * 若 type 缺失或不在白名单内，Service 会返回 400 而不是 500。
 */
@Data
public class PrivacySaveVO {
    /** 隐私项：phone / email / emial（历史拼写）/ qq / wx / gender */
    @Pattern(regexp = "(phone|email|emial|qq|wx|gender)")
    String type;
    /** 是否公开展示 */
    boolean status;
}
