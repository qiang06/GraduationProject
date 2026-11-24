package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.StoreImage;
import org.apache.ibatis.annotations.Mapper;

/**
 * 图片记录表 {@code db_store_image} 的数据访问层。
 *
 * <p>注意 {@link StoreImage} 没有主键、也不实现 {@code BaseData}：
 * 这张表只是「MinIO 对象名 → 原始文件名」的附加信息，按 uid 查列表即可，
 * 因此只用到 {@code selectList}/{@code insert}/{@code delete}。
 */
@Mapper
public interface ImageServiceMapper extends BaseMapper<StoreImage> {
}
