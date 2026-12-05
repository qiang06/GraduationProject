package com.myproject.entity.vo.response;

import lombok.Data;

/**
 * 个人资料展示 VO，按同名字段从 {@code AccountDetails} 反射拷贝。
 *
 * <p>字段为 null 表示「用户没填」或「隐私开关关掉了」，前端统一显示占位文案，
 * 后端不会额外说明是哪种原因（避免泄露隐私开关状态）。
 *
 * <p>职责与位置：{@code GET /api/user/details} 的出参，供「资料设置」页回填表单。
 * 数据来源是 {@code db_account_details}；他人视角的作者面板走另一个类 {@code TopicAuthorVO}，
 * 那份才会按 {@code db_account_privacy} 逐字段过滤，两者的 null 语义不同，不要混用。
 * <p>关键设计：由 {@code BaseData.asViewObject()} 用反射按同名字段拷贝，所以本类字段名必须与实体
 * {@code AccountDetails} 完全一致；一旦改名，值会静默变成 null，编译期不报错，排查成本很高。
 * <p>已知坑：这里是「自己看自己」，不做隐私过滤 —— 用户能看到自己关掉展示的手机号，
 * 否则资料设置页会显示成空、让人以为数据丢了。真正的过滤发生在他人视角的详情接口里。
 * <p>另一个坑：{@code gender} 是基本类型 int，库里没有资料行时 {@code new AccountDetails()}
 * 会给 0（=男），前端无法区分「没填」和「选了男」，所以业务上把 0 当默认值用，不做「未填写」表达。
 */
@Data
public class AccountDetailsVO {
    /** 性别：0 男、1 女 */
    // 基本类型，缺省 0；不改成 Integer 是为了让前端拿到的标签一定有值，不用写三种分支
    int gender;
    /** 手机号 */
    // 可空；用户视角下为 null 只代表「没填」，不代表被隐私开关隐藏（隐藏只作用于他人视角）
    String phone;
    /** QQ 号 */
    String qq;
    /** 微信号 */
    // 微信/QQ 都是自由文本，后端不做格式校验：有人填号、有人填「同手机号」，强行校验反而挡正常输入
    String wx;
    /** 个人简介 */
    // 长度上限在入参 VO 上卡住（DetailsSaveVO 的 @Length），这里只是原样透出，不再二次加工
    String desc;
}
