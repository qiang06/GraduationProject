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
 */
@Data
@TableName("db_notice")
public class Notice implements BaseData {
    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 通知标题 */
    String title;
    /** 通知分类，如「教务」「考试」「活动」 */
    String category;
    /** 正文富文本 HTML，读取时再 sanitize */
    String content;
    /** 是否置顶：非 0 置顶，列表按 top 倒序 + 发布时间倒序 */
    Integer top;
    /** 发布单位，如「教务处」 */
    String publisher;
    /** 发布时间，列表展示用 */
    @TableField("publish_time")
    Date publishTime;
    /** 最后修改时间 */
    @TableField("update_time")
    Date updateTime;
}
