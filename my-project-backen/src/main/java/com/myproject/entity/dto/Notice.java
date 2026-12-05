package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.myproject.entity.BaseData;
import lombok.Data;

import java.util.Date;

/**
 * 教务通知 {@code db_notice}，由管理员在 {@code /admin/campus} 录入。
 *
 * <p>注意：这是本地维护的演示数据，并没有对接学校教务系统，不要当成实时同步。
 * 正文为 sanitize 后的富文本 HTML。
 *
 * <p>架构位置：属于「校园服务」模块的三张表之一（另有 db_course 个人课程表、db_library_resource 图书馆资源）。
 * 读取路径是 NoticeService 分页查列表 → 列表接口只返回摘要（NoticePreviewVO，正文截断），
 * 详情接口才返回全文（NoticeVO），因为通知正文可能有上万字，列表带上会明显拖慢首屏。
 *
 * <p>关键设计与坑：① {@code top} 用整型而非 boolean，排序时直接按它倒序，将来若要支持多级置顶不用改表结构；<br>
 * ② {@code publishTime} 是展示用的「通知落款时间」，与 {@code updateTime}（后台最后改动时间）不是一回事，
 * 修改通知正文不应该把落款时间改掉；<br>
 * ③ 正文入库与读取都会过 ContentSanitizer，所以库里存的已经是白名单 HTML，
 * 但历史数据仍按「读取时再清一遍」处理。
 */
@Data
@TableName("db_notice")
public class Notice implements BaseData {
    /** 主键，自增 */
    // 详情页路由 /index/notices/:id 直接用它；分页列表也靠它做游标定位
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 通知标题 */
    // 关键词搜索与列表主标题；太长时前端 CSS 省略号截断，不在这里切
    String title;
    /** 通知分类，如「教务」「考试」「活动」 */
    // 与图书馆的 category 一样是自由文本 + 前端固定下拉，不单独建分类表
    String category;
    /** 正文富文本 HTML，读取时再 sanitize */
    // 由管理端 RichTextEditor 产出，所以必然带标签；列表接口会把它压成纯文本摘要，不原样返回
    String content;
    /** 是否置顶：非 0 置顶，列表按 top 倒序 + 发布时间倒序 */
    // 用 Integer 而不是 boolean，是为了和数据库 TINYINT 语义一致，且将来加多级置顶不必改类型
    Integer top;
    /** 发布单位，如「教务处」 */
    // 纯展示字段，用户端不可编辑；留空时前端不渲染这一行
    String publisher;
    /** 发布时间，列表展示用 */
    // 不依赖数据库默认值，由管理端在保存时显式给出，便于补录历史通知
    @TableField("publish_time")
    Date publishTime;
    /** 最后修改时间 */
    // 每次保存刷新，管理端列表据此显示「最近编辑」，与 publishTime 分开避免改错落款
    @TableField("update_time")
    Date updateTime;
}
