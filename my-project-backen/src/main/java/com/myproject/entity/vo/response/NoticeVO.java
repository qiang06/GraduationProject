package com.myproject.entity.vo.response;

import lombok.Data;

import java.util.Date;

/**
 * 教务通知详情（含完整正文）。
 *
 * <p>{@code content} 是入库时已 sanitize 的富文本 HTML，前端直接 v-html 渲染。
 *
 * <p>职责与位置：实体层 vo.response，对应 DTO {@code entity/dto/Notice}；
 * 由 {@code NoticeServiceImpl#getDetail} 主键查出实体后反射拷贝，并用
 * {@code ContentSanitizer} 把正文再洗一遍，最后经 {@code CampusController} 的
 * 「通知详情」接口（{@code GET /api/campus/notices/{id}}）下发。
 * <p>设计要点：与列表用的 {@code NoticePreviewVO} 刻意分开——只有这个 VO 带完整正文，
 * 且 {@code top}/{@code publishTime} 等字段在前端同样要展示，所以两边字段名保持一致，
 * 由 {@code asViewObject} 一份实体拷两个 VO，不需要手写转换。
 * <p>已知坑：正文在**读取时**还要再 sanitize 一次（写库时已经洗过）——历史数据可能由旧版白名单写入，
 * 或被直接改过数据库，这一层是 v-html 渲染前的最后一道闸，不能省；另外
 * {@code publishTime} 是落款时间，{@code updateTime} 是后台最后改动时间，改正文不应改动落款。
 */
@Data
public class NoticeVO {
    /** 通知 id */
    Integer id;
    /** 标题 */
    String title;
    /** 分类，如「教务」「考试」；自由文本，由管理端下拉选择 */
    String category;
    /** 正文 HTML，已过 jsoup 白名单；前端必须用 v-html 渲染，不能当纯文本插值 */
    String content;
    /** 是否置顶：1 置顶；详情页用它显示「置顶」角标，排序在列表接口中生效 */
    Integer top;
    /** 发布单位，如「教务处」；纯文本，为空时前端不渲染该行 */
    String publisher;
    /** 发布（落款）时间：管理员补录历史通知时可能早于 updateTime，不要用它判断新旧 */
    Date publishTime;
    /** 最后修改时间：每次保存由后端刷新，管理端列表据此显示「最近编辑」 */
    Date updateTime;
}
