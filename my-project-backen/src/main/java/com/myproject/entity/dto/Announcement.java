package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.myproject.entity.BaseData;
import lombok.Data;

import java.util.Date;

/**
 * 论坛公告：单行配置，id 固定为 1。
 * 内容为 HTML（入库前经 ContentSanitizer 过滤），帖子广场右上角卡片用 v-html 渲染。
 */
@Data
@TableName("db_forum_announcement")
public class Announcement implements BaseData {
    /** 主键，固定为 1（保存走 saveOrUpdate，不做多行列表） */
    @TableId
    Integer id;
    /** 公告标题，≤50 字 */
    String title;
    /** 公告正文，富文本 HTML，读取时再 sanitize 一次 */
    String content;
    /** 最近一次更新时间，管理端展示「上次更新」 */
    @TableField("update_time")
    Date updateTime;
}
