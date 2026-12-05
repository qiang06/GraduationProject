package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 隐私开关的读取结果（安全设置页的勾选状态）。
 *
 * <p>true = 对他人可见，false = 隐藏。注意这里没有 {@code emial} 那个历史拼写字段。
 *
 * <p>职责与位置：{@code GET /api/user/privacy} 的出参，数据来自 {@code db_account_privacy}，
 * 由 {@code AccountPrivacyServiceImpl#accountPrivacy} 查出来（无记录时返回 new 出来的全 false 对象），
 * 再用 {@code asViewObject} 反射拷成本 VO。写入走的是 {@code PrivacySaveVO} + {@code /save-privacy}。
 * <p>关键设计：读写用「一次一项」的请求体、读取却一次给全量 —— 因为安全设置页打开时要把所有开关
 * 一次性渲染成勾选状态，而保存时每勾一下就是一次独立请求，没必要整表提交。
 * <p>已知坑：① 全部用基本类型 boolean，所以「用户从没设置过」也表现为 false（隐藏），
 * 这正是安全的默认值，不需要再区分「未设置」；② 写入端的 {@code emial} 是历史拼写，
 * 读出来只认 {@code email}，两条历史拼写最终落到同一列（Service 的 switch 里合并成同一个 case）。
 */
@Data
public class AccountPrivacyVO {
    /** 手机号是否公开 */
    // 基本类型，缺省 false = 隐藏；前端 el-switch 直接绑它，不用处理 null 的三态
    boolean phone;
    /** 邮箱是否公开 */
    // 注意与写入端区分：请求体里 email 和 emial 都映射到这一列，读出时只有 email 一个名字
    boolean email;
    /** 微信是否公开 */
    boolean wx;
    /** QQ 是否公开 */
    // 微信/QQ 顺序与实体、VO、前端无关，反射拷贝只认字段名，不认顺序，别把两列写反名字
    boolean qq;
    /** 性别是否公开 */
    // 关掉后他人视角的 gender 变成 null，前端显示「已隐藏或未填写」，而不是显示成 0（男）
    boolean gender;
}
