package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * 单项隐私开关的保存请求体：前端每勾选一次就单独提交一项。
 *
 * <p>{@code status} 语义是「是否公开」，true 公开、false 隐藏。
 * 正则里同时保留了 {@code email} 和 {@code emial}：后者是历史拼写错误，兼容旧前端；
 * 若 type 缺失或不在白名单内，Service 会返回 400 而不是 500。
 *
 * <p>职责与位置：{@code POST /api/user/save-privacy} 的请求体，由 {@code AccountController}
 * 接收、{@code AccountPrivacyServiceImpl#savePrivacy} 消费；一次只改一项，
 * 对应 {@code db_account_privacy} 的一个 boolean 列（false = 隐藏）。
 * <p>关键设计：{@code status} 用基本类型 boolean 而不是 Boolean —— 这是唯一一个「缺省即 false（隐藏）」
 * 更安全的字段：漏传等价于关闭展示，属于失败时收紧权限的方向；换成 Boolean 反而要额外判空。
 * <p>已知坑：{@code @Pattern} 用的是 {@code Matcher.matches()}（整串匹配），所以正则不需要自己写
 * {@code ^...$}；同时它对 null 放行，因此「不传 type」不会在这里被拦下，兜底靠 Service 里的判空。
 */
@Data
public class PrivacySaveVO {
    /** 隐私项：phone / email / emial（历史拼写）/ qq / wx / gender */
    @Pattern(regexp = "(phone|email|emial|qq|wx|gender)")
    // 白名单正则表达「只接受这 6 项」：Service 的 switch 也有 default 兜底，两层防护是为了防止以后加字段忘了同步
    String type;
    /** 是否公开展示 */
    // 用 boolean 而非 Boolean：前端漏传时默认 false（隐藏），出错方向是「更保守」，不会意外泄露联系方式
    boolean status;
}
