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
 *
 * <p>为什么用「表」而不是配置文件：公告要能在管理后台改富文本，写 yml 就得重启服务；
 * 只留一行也让「读公告」永远是主键查询，不需要 order by / limit。
 * <p>坑：新增/修改都走 {@code saveOrUpdate}，Service 里从不 insert 第二行（AGENTS.md 坑 32）；
 * 判空必须按纯文本做（{@code <p> </p>} 这类空标签不算有内容），否则会存进一条「看起来非空、实际空白」的公告。
 */
@Data
@TableName("db_forum_announcement")
public class Announcement implements BaseData {
    /** 主键，固定为 1（保存走 saveOrUpdate，不做多行列表） */
    // 不写 IdType.AUTO：主键由 Service 显式赋成 1，自增会插出第二行，公告就变成列表了
    @TableId
    Integer id;
    /** 公告标题，≤50 字 */
    // 上限由管理端 VO 的 @Size 校验，前端再提示「标题」不能为空
    String title;
    /** 公告正文，富文本 HTML，读取时再 sanitize 一次 */
    // 写库前、读出来各过滤一遍：库里可能残留历史数据，v-html 渲染前必须保证是白名单标签
    String content;
    /** 最近一次更新时间，管理端展示「上次更新」 */
    // 列名 update_time 与字段名不同名，必须显式 @TableField；时间由 Service 在保存时赋值（库里的 NOW() 是 UTC，会早 8 小时）
    @TableField("update_time")
    Date updateTime;
}
