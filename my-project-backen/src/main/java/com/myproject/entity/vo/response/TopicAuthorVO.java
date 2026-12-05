package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 帖子作者信息，按 db_account_privacy 过滤后再下发。
 * 为 null 的字段表示「对方设置为隐藏」或「未填写」，前端统一显示为未填写。
 *
 * <p>职责与位置：实体层 vo.response，只作为 {@code TopicDetailVO#author} 的内嵌结构出现，
 * 由 {@code TopicPostServiceImpl#buildAuthor} 拼装——先建空对象，匿名分支只填用户名，
 * 正常分支查 {@code db_account} / {@code db_account_details} 后逐字段按隐私开关过滤。
 * <p>设计要点：「隐藏」一律用 {@code null} 而不是空串或掩码，前端据此统一显示
 * 「已隐藏或未填写」；{@code id}/{@code username}/{@code avatar} 属于公开基础信息，
 * 不受任何开关影响，因为详情页左侧面板和列表头像都要用它们。
 * <p>已知坑：① 账号被物理注销后帖子还在，此时只有一个 {@code username="未知用户"} 的空对象，
 * 其余字段全 null，前端不能假定 {@code id} 一定有值；② 只注册没填过资料的账号
 * {@code db_account_details} 整行不存在，除用户名外全部为空，不能当成「全部隐藏」处理。
 */
@Data
public class TopicAuthorVO {
    /** 作者账号 id：匿名帖对旁观者为 null，作者本人看自己仍是真实 id */
    Integer id;
    /** 用户名：匿名帖对旁观者固定为「匿名同学」，账号已注销时为「未知用户」，始终有值 */
    String username;
    /** 头像路径（MinIO 相对路径）；为 null 时前端渲染默认头像，不要在后端塞兜底图 */
    String avatar;
    /** 邮箱（受隐私开关控制）；开关名为 email，历史数据里还兼容过错拼 emial */
    String email;
    /** 性别：0 男、1 女（受隐私开关控制）；注意 0 是有效值，不能和「隐藏」的 null 混为一谈 */
    Integer gender;
    /** 手机号（受隐私开关控制） */
    String phone;
    /** QQ（受隐私开关控制） */
    String qq;
    /** 微信（受隐私开关控制） */
    String wx;
    /** 个人简介（受隐私开关控制）；实际 buildAuthor 未对简介做开关判断，简介始终下发——它本就是对外自我介绍 */
    String desc;
}
