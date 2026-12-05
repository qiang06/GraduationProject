package com.myproject.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 管理端保存论坛公告的请求体。
 *
 * <p>公告是单行配置（id 固定 1），保存即覆盖；正文是富文本 HTML，
 * 入库存 sanitize 后的结果，判空按纯文本算（只有空标签也算空）。
 *
 * <p>架构位置：只被 {@code POST /api/admin/forum/announcement} 使用，是「请求入参」而非持久化实体，
 * 所以放在 {@code vo.request} 包、不实现 BaseData、也没有 id 字段 —— 单行配置的主键由服务端写死。
 *
 * <p>关键设计与坑：① 校验分两层：本类的注解只挡住「格式不对」（空值、超长），
 * 「内容为空标签」这种语义要在 Service 里按纯文本判，注解无能为力；<br>
 * ② {@code @Length} 只设 max，没有 min —— 因为下限定不了，富文本一个「a」也是合法公告；<br>
 * ③ 正文上限 20000 字符是硬编码在注解里的，前端编辑器没有同步限制，
 * 超限时用户只会看到一条 400 提示，改限制时两边都要改。
 */
@Data
public class AnnouncementSaveVO {
    /** 公告标题，≤50 字 */
    // @NotBlank 拦纯空白串：省略 title 直接保存会把公告卡片标题变成空白，用户以为没生效
    @NotBlank(message = "公告标题不能为空")
    // 50 字是列表卡片一行的显示容量，超出会被 CSS 截断但库里会膨胀
    @Length(max = 50)
    String title;

    /** 公告正文富文本 HTML，≤20000 字符，入库前经 ContentSanitizer 白名单过滤 */
    // 这一条只挡住完全缺字段；「<p> </p>」这种空标签要靠 Service 按纯文本判空，否则公告会显示成一片空白
    @NotBlank(message = "公告内容不能为空")
    // 按字符数而非字节数限制，因为中文字符在此场景下与前端字数统计口径一致
    @Length(max = 20000)
    String content;
}
