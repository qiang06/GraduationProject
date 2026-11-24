package com.myproject.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.myproject.entity.BaseData;
import lombok.Data;

import java.util.Date;

/**
 * 图书馆资源 {@code db_library_resource}，管理员在 {@code /admin/campus} 维护。
 *
 * <p>没有借阅概念：要么只提供外链（{@code url}），要么由管理员上传 PDF/EPUB
 * 供站内阅读（{@code fileUrl/fileSize/fileType}）。两者可以同时存在。
 */
@Data
@TableName("db_library_resource")
public class LibraryResource implements BaseData {
    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 书名 */
    String title;
    /** 作者 */
    String author;
    /** 分类：专业 / 文学 / 考试 / 其他 */
    String category;
    /** 封面图在 MinIO 的路径（走 /api/image/cache 上传） */
    String cover;
    /** 内容简介，纯文本 */
    String description;
    /** 外部链接，必须是 http/https；没有站内文件时点它跳转 */
    String url;
    /** 站内阅读文件在 MinIO 的路径（{@code /library/<uuid>.pdf|epub}），为空表示不支持站内阅读 */
    @TableField("file_url")
    String fileUrl;
    /** 文件字节数，详情页展示大小 */
    @TableField("file_size")
    Long fileSize;
    /** 文件类型：{@code pdf} 或 {@code epub}，决定前端用 PDF.js 还是 epub.js 渲染 */
    @TableField("file_type")
    String fileType;
    /** 创建时间 */
    @TableField("create_time")
    Date createTime;
    /** 最后修改时间 */
    @TableField("update_time")
    Date updateTime;
}
