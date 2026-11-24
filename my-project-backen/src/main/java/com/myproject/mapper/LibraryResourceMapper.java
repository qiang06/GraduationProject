package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.LibraryResource;
import org.apache.ibatis.annotations.Mapper;

/**
 * 图书馆资源表 {@code db_library_resource} 的数据访问层。
 *
 * <p>列表的分页、按分类/关键字筛选都用 {@link BaseMapper} 的条件构造器完成；
 * 电子书文件本身存在 MinIO，这里只存路径、大小和类型。
 */
@Mapper
public interface LibraryResourceMapper extends BaseMapper<LibraryResource> {
}
