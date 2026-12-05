package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

import java.util.Map;

/**
 * 发帖请求体。
 *
 * <p>标题用白名单正则拦住纯符号/emoji 标题；正文是富文本 HTML，
 * 真正的 XSS 清洗在 Service 里由 {@code ContentSanitizer} 完成，不依赖前端。
 *
 * <p>架构位置：{@code POST /api/forum/create} 的入参，经校验后由 TopicPostServiceImpl 组装成 Topic 落库。
 * 它同时承担「普通帖子」和「失物招领/校园活动/表白墙」两类表单 —— 后者特有的字段都塞在 {@code extra} 里，
 * 所以新增一个分类专属字段不需要改这个类的结构，只要改白名单。
 *
 * <p>关键设计与坑：① 标题的正则白名单是「保守」取向：它挡掉了 emoji 和特殊符号，
 * 因为标题会出现在列表卡片、通知文案、甚至控制台日志里，脏字符的破坏面比正文更大；
 * 放宽它会让前端报错文案与实际不符，改规则要两边一起改；<br>
 * ② {@code extra} 故意声明成 {@code Map<String, Object>} 且不加任何注解：
 * 键的合法性由 TopicPostServiceImpl 的白名单（EXTRA_KEYS）在服务端裁掉，
 * 值会被 jsoup 去标签并截断到 120 字，所以这里不能也不该做类型约束；<br>
 * ③ 正文的 20000 字符上限与库里的 TEXT 容量留了余量；超限是 400 而不是截断，避免悄悄吃掉用户写的内容。
 */
@Data
public class CreateTopicVO {
    /** 标题：1~30 字，只允许中英文、数字与常见标点 */
    // @NotBlank 与正则里的加号重复但保留：先给「不能为空」这种可读提示，再落到「格式不合法」
    @NotBlank
    // 白名单正则：中英文、数字、空白与常见中英标点；emoji 与不可见字符都进不来
    @Pattern(regexp = "^[a-zA-Z0-9\\u4e00-\\u9fa5\\s~!?,.\"'_+\\-、。！？～【】「」（）]+$")
    // 30 字是列表卡片一行的展示上限；min=1 与 @NotBlank 一起兜住空标题
    @Length(min = 1, max = 30)
    String title;

    /** 分类 id（{@code db_topic_type.id}） */
    // @NotNull 必须加：没分类的帖子在列表里无法被任何筛选命中，等于发出去就消失了
    @NotNull
    // 下界 1 同时挡住前端「全部」伪分类的 id=0 漏传上来
    @Min(1)
    Integer type;

    /** 正文富文本 HTML，≤20000 字符 */
    // 与标题同样的道理：正文为空不该产生一条空帖
    @NotBlank
    // 按字符数限制而不是字节数，与前端编辑器的字数统计口径一致
    @Length(min = 1, max = 20000)
    String content;

    /** 类型专属字段，按分类白名单过滤后存进 db_topic.extra */
    // 允许 null（普通分类没有额外字段）；键名与取值都由服务端白名单把关，前端传多传错都被静默丢弃
    Map<String, Object> extra;
}
