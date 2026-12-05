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
 *
 * <p>架构位置：本表是「在线图书馆」的数据源头，前端 LibraryList 取列表、LibraryDetail 取详情，
 * 详情里还会再拼上当前用户的阅读进度（LibraryProgress）一起返回；文件本身放在 MinIO，本表只存路径。
 *
 * <p>关键设计与坑：① 文件流绝不能走 {@code /images/**} 静态路由，必须走
 * {@code /api/campus/library/{id}/file}（要登录校验 + 支持 Range 分段），否则 PDF.js 拉大文件会失败；<br>
 * ② {@code fileType} 决定前端加载哪套渲染器（pdfjs-dist / epubjs），所以它必须与真实文件一致，
 * 由上传接口根据校验结果写入而不是前端填；<br>
 * ③ 删除或替换资源时要同步删 MinIO 文件与该书所有用户的进度，否则留下孤儿对象；
 * <br>④ 实现 {@link BaseData}，因此可以直接反射转成 LibraryResourceVO。
 */
@Data
@TableName("db_library_resource")
public class LibraryResource implements BaseData {
    /** 主键，自增 */
    // 前端阅读页的路由参数 /read/:id 就是它，进度接口也按它归属资源
    @TableId(type = IdType.AUTO)
    Integer id;
    /** 书名 */
    // 列表页的主标题，也是关键词搜索时 LIKE 的字段之一
    String title;
    /** 作者 */
    // 可为空（部分资料是汇编／匿名）；搜索时与 title 一起参与匹配
    String author;
    /** 分类：专业 / 文学 / 考试 / 其他 */
    // 前端用固定下拉维护，不做独立分类表，避免为一个纯展示字段多一次联表
    String category;
    /** 封面图在 MinIO 的路径（走 /api/image/cache 上传） */
    // 存的是相对路径，前端要拼 axios.defaults.baseURL + '/images' 才能取到图
    String cover;
    /** 内容简介，纯文本 */
    // 纯文本而非富文本：列表卡片直接插值渲染，省掉一次 sanitize 与 v-html 的 XSS 风险
    String description;
    /** 外部链接，必须是 http/https；没有站内文件时点它跳转 */
    // 服务端保存前要校验协议，javascript: 之类的伪协议必须拒掉，否则等于在站内放了 XSS 入口
    String url;
    /** 站内阅读文件在 MinIO 的路径（{@code /library/<uuid>.pdf|epub}），为空表示不支持站内阅读 */
    // 为空是常态（只做书目展示），详情页据此决定是否显示「在线阅读」按钮
    @TableField("file_url")
    String fileUrl;
    /** 文件字节数，详情页展示大小 */
    // 用 Long 而非 Integer：50MB 的上限虽在 int 范围内，但保留类型余量避免将来放宽限制时溢出
    @TableField("file_size")
    Long fileSize;
    /** 文件类型：{@code pdf} 或 {@code epub}，决定前端用 PDF.js 还是 epub.js 渲染 */
    // 只允许这两个值；前端按它拆成两套完全不同的渲染逻辑，填错会让阅读页直接白屏
    @TableField("file_type")
    String fileType;
    /** 创建时间 */
    // 服务端写入，用于管理端列表的默认倒序，让最新添加的书排在前面
    @TableField("create_time")
    Date createTime;
    /** 最后修改时间 */
    // 编辑后刷新，管理端可据此提示「刚更新过」，也便于排障
    @TableField("update_time")
    Date updateTime;
}
