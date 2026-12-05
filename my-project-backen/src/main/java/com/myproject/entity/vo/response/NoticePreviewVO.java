package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 教务通知列表项（不含完整正文）。
 *
 * <p>{@code summary} 是服务端从富文本正文里提取的纯文本摘要，避免列表页一次性下发大量 HTML。
 *
 * <p>职责与位置：实体层 vo.response，对应 DTO {@code entity/dto/Notice}；
 * 由 {@code NoticeServiceImpl#listPublished} 逐条把实体反射拷成这个 VO，再交给
 * {@code PageVO} 拼分页结果下发到前端「教务通知」列表页；点进详情才走 {@code NoticeVO} 拿全文。
 * <p>设计要点：列表和详情拆成两个 VO 而不是一个带 null 的类，是为了让「正文」在列表路径上
 * 根本不存在——{@code asViewObject} 只拷同名字段，Notice 的 content 找不到落点就自动跳过，
 * 从类型上杜绝列表误带富文本的可能。
 * <p>已知坑：{@code summary} 不是数据库列，是 {@code ContentPreview.preview(content, 100)} 的产物，
 * 因此它对历史遗留的 Quill Delta 正文也做过兼容；{@code top} 只影响排序（置顶优先），
 * 不是过滤条件，置顶与普通通知在同一个分页里按顺序混排。
 */
@Data
public class NoticePreviewVO {
    /** 通知 id：列表项点击后用它拼 /index/notices/{id} */
    Integer id;
    /** 标题，列表卡片第一行 */
    String title;
    /** 分类，如「教务」「考试」「就业」；前端按它做筛选，库里是自由文本不是枚举 */
    String category;
    /** 是否置顶：1 置顶（排序时置顶优先），0 普通 */
    Integer top;
    /** 发布单位，如「教务处」；纯文本，允许为空 */
    String publisher;
    /** 发布时间；由管理员选填，缺省时以前端展示「未发布」兜底 */
    Date publishTime;
    /** 纯文本摘要，由正文提取（默认截 100 字），不含 HTML 标签与图片，前端直接插值输出 */
    String summary;
}
