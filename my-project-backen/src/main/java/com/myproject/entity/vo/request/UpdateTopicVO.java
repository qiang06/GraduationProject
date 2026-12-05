package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

import java.util.Map;

/**
 * 编辑帖子的请求体：与发帖基本一致，只多了一个必填的 {@code id}。
 *
 * <p>编辑后要清 {@code topic:preview:} 缓存，否则列表上的标题和摘要还是旧的（见坑 14）。
 *
 * <p>职责与位置：{@code POST /api/forum/update} 的请求体，由 {@code ForumController#updateTopic}
 * 接收后调用 {@code TopicPostServiceImpl#updateTopic(uid, vo)}；它只描述「用户能改的那几列」，
 * 置顶 / 锁定 / 屏蔽这些管理端字段刻意不在这里出现。
 * <p>关键设计：Service 用 {@code update().set(...)} 显式列出 title/content/type/extra 四列，
 * 而不是「查出实体改完再 updateById」—— 后者会把整行写回，管理员同时置顶或屏蔽时会被这次编辑覆盖掉。
 * <p>已知坑：① 正文在 Service 里过 {@code ContentSanitizer} 白名单，前端传的 script/onerror 会被静默剥掉，
 * 所以「存进去再读出来」的 HTML 可能与提交的不完全一样；② {@code extra} 的 status 字段会继承库里旧值
 * （normalizeExtra 的 existingExtra 参数），否则作者改个标题就会把「已找回」重置回「寻找中」。
 */
@Data
public class UpdateTopicVO {
    /** 帖子 id */
    @NotNull
    @Min(1)
    // id 必填且必须为正：Service 用它判断「帖子是否存在」「是不是作者本人」，缺了就只能返回 400
    Integer id;

    /** 标题，规则同发帖 */
    @NotBlank
    @Pattern(regexp = "^[a-zA-Z0-9\\u4e00-\\u9fa5\\s~!?,.\"'_+\\-、。！？～【】「」（）]+$")
    @Length(min = 1, max = 30)
    // 白名单字符集与发帖完全一致：只收中英文数字加常见标点，把 <>{} 之类挡在标题外，省掉一次转义
    String title;

    /** 分类 id */
    @NotNull
    @Min(1)
    // 允许改分类，但 Service 会先 selectById 确认目标分类存在，防止改成已删除或伪造的 id
    Integer type;

    /** 正文富文本 HTML，≤20000 字符 */
    @NotBlank
    @Length(min = 1, max = 20000)
    // 上限 20000 字符是按 HTML 算的（含标签），比纯文本 2000 字宽松，因为富文本标签会占掉大量字符
    String content;

    /** 类型专属字段，同样要过 EXTRA_KEYS 白名单 */
    // 用 Map 而非固定字段：失物招领/校园活动各有自己的键，白名单在 Service 的 EXTRA_KEYS 里，新增字段只需改一处
    Map<String, Object> extra;
}
