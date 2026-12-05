package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.LibraryResource;
import org.apache.ibatis.annotations.Mapper;

/**
 * 图书馆资源表 {@code db_library_resource} 的数据访问层。
 *
 * <p>列表的分页、按分类/关键字筛选都用 {@link BaseMapper} 的条件构造器完成；
 * 电子书文件本身存在 MinIO，这里只存路径、大小和类型。
 *
 * <p>调用方：{@code CampusController} 走 {@code LibraryServiceImpl}（列表/详情/「继续阅读」/进度），
 * {@code CampusAdminController} 也走同一个 Service 的管理方法（增删改、上传电子书后回填
 * fileUrl/fileSize/fileType）。用户端与管理端共用一个实现，所以方法名带 {@code Admin} 区分权限范围。
 *
 * <p>三个文件字段的约定：只有 pdf/epub 两种 type；{@code fileUrl} 为空表示这本书只有外部链接
 * （{@code url} 必须是 http/https），前端据此决定是否显示「在线阅读」。
 * 所以上传失败时不要写入半截状态，宁可整条资源保持「仅外链」。
 *
 * <p>删资源要连带删 MinIO 对象和 {@code db_library_progress} 里的进度行，这属于 Service 的职责 ——
 * 本接口只删表行，单删会造成孤儿文件。
 */
@Mapper
public interface LibraryResourceMapper extends BaseMapper<LibraryResource> {
}
