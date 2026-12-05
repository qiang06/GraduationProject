package com.myproject.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 管理端新增/修改教务通知的请求体。
 *
 * <p>正文是富文本 HTML（≤50000 字符），入库前统一 sanitize；
 * {@code top} 用包装类型 {@code Boolean} + {@code @NotNull}，这样才能区分「没传」和「传了 false」。
 *
 * <p>职责与位置：{@code POST /api/admin/campus/notices/save} 的请求体，由
 * {@code CampusAdminController#saveNotice} 接收、{@code NoticeServiceImpl#saveNotice} 处理。
 * 通知是本地维护的演示数据，学校没有开放教务接口，所以这条链路不涉及任何外部系统。
 * <p>关键设计：正文用 {@code @Length}（按字符数）而不是字节数，因为富文本里带大量 HTML 标签；
 * 真正的判空在 Service 里对 sanitize 之后的结果做，{@code <p>&nbsp;</p>} 这种「看着有内容」的正文会被拦下。
 * <p>已知坑：编辑走 {@code id != null} 分支，此时不能重置 publishTime，否则改个错别字就会把「9 月发布」
 * 变成「刚刚发布」，列表排序会乱；这条规则靠 Service 的 if/else 保证，VO 层无法表达。
 */
@Data
public class NoticeSaveVO {
    /** 通知 id：null = 新增，非 null = 修改 */
    // 新增与编辑共用一个接口、一个 VO，靠 id 是否为空分叉，减少一半的 Controller 方法
    Integer id;

    /** 标题 */
    @NotBlank
    @Length(max = 120)
    // 标题在列表页只显示一行，120 字已经超出可视宽度，再长也只是被截断
    String title;

    /** 分类，如「教务」「考试」「活动」 */
    @NotBlank
    @Length(max = 20)
    // 分类是自由文本而非枚举：筛选值直接来自库里的 distinct category，加分类不用改代码
    String category;

    /** 正文富文本 HTML */
    @NotBlank
    @Length(max = 50000)
    // 5 万字符是按 Quill 富文本的膨胀比留的余量：一篇通知纯文本几千字，转成 HTML 后常翻 2~3 倍
    String content;

    /** 是否置顶 */
    @NotNull
    // 必须 @NotNull：置顶与否直接影响列表排序，缺省值会让「不置顶」的通知被误当置顶（或反之）
    Boolean top;

    /** 发布单位，如「教务处」 */
    @Length(max = 50)
    // 允许为空：Service 在没填时兜底成「教务处」，避免列表出现空白署名
    String publisher;
}
