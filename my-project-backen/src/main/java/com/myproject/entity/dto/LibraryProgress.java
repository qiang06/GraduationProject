package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 在线阅读进度：一个用户对一本书只有一行，(uid, rid) 唯一。
 * page 是 PDF 页码，total_pages 用来算 percent，也方便列表显示「第 x / y 页」。
 */
@Data
@TableName("db_library_progress")
public class LibraryProgress {
    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 用户 id */
    Integer uid;
    /** 资源 id（{@code db_library_resource.id}） */
    Integer rid;
    /** 当前进度位置：PDF 是页码；EPUB 是 epub.js 的 locations 位置索引 */
    Integer page;
    /** 总页数/总位置数，用于算百分比 */
    @TableField("total_pages")
    Integer totalPages;
    /** 阅读百分比 0~100，由服务端按 page/totalPages 计算后落库，前端只读 */
    Integer percent;
    /** 最近一次保存时间，列表「继续阅读」按此排序 */
    @TableField("update_time")
    Date updateTime;
}
