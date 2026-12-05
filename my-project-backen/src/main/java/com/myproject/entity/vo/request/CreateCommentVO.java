package com.myproject.entity.vo.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.hibernate.validator.constraints.Length;

/**
 * 发表评论/回复的请求体。
 *
 * <p>{@code quote} 为 null 时是顶层评论，非 null 时是回复；服务端据此算顶层 {@code root_id}
 * 并检查层级（最多 10 层，见坑 4）。
 *
 * <p>架构位置：{@code POST /api/forum/comment} 的入参，最终落 db_topic_comment。
 * 这个 VO 只携带「用户输入」，{@code root_id}、作者 uid、时间、楼层信息全部由服务端补，
 * 前端传什么都不采用 —— 尤其是 uid，绝不能让前端指定评论者。
 *
 * <p>关键设计与坑：① 这里刻意<b>不</b>放 {@code rootId}：顶层根的推导必须由父评论的 root_id 继承而来，
 * 让前端传会被篡改成别的楼的根，评论树会串楼；<br>
 * ② 两层长度限制是有意的：注解里 20000 字符只是防止超大请求进业务层，
 * 「纯文本 ≤2000 字」需要先剥标签才知道，只能在 Service 里用 ContentPreview 判；<br>
 * ③ {@code @Min(1)} 加在 quote 上而不是 {@code @NotNull}：null 是合法的顶层评论语义，
 * 但历史数据里的 {@code quote=-1} 这种哨兵值必须挡在门外（p4 已把旧值改成 NULL）。
 */
@Data
public class CreateCommentVO {
    /** 所属帖子 id */
    // @NotNull + @Min(1)：缺 tid 无法确定评论挂在哪，0 和负数在库里也不存在
    @NotNull
    @Min(1)
    Integer tid;

    /**
     * 富文本 HTML。纯文本上限 2000 字、HTML 上限 20000 字符由 Service 校验；
     * 这里保留一个宽松的硬上限，防止超大请求直接进业务层。
     */
    // @NotBlank 挡的是空串：只有空格的 HTML 片段也算「没写内容」，不该产生一条空评论
    @NotBlank
    // 20000 与 ContentSanitizer 之后的落库长度一致；真正「纯文本 2000 字」的判定在 Service
    @Length(max = 20000)
    String content;

    /** 直接父评论 id；顶层评论为 null */
    // 只加下界不加 @NotNull：null 表示顶层；@Min(1) 是为了把 -1 之类的历史哨兵值挡在入口
    @Min(1)
    Integer quote;
}
