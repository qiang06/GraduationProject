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
 *
 * <p>表名以 {@link StoreImage} 上的 {@code @TableName("db_image_store")} 为准
 * （上面括注的 {@code db_store_image} 是早期文档的写法）。
 *
 * <p>职责边界：真正的图片字节在 MinIO（bucket {@code study}），本表只记
 * 「对象名 → 原始文件名 + 上传时间 + uid」。所以<b>删行不等于删文件</b>，
 * 反过来 MinIO 里的对象也可能没有对应记录（上传后取消就成孤儿），对账要两边都看。
 *
 * <p>注意本表没有主键：MyBatis-Plus 的 {@code selectById}/{@code updateById} 在这里不可用，
 * 需要定位单行只能按 uid + name 条件删除。
 */
@Mapper
public interface ImageServiceMapper extends BaseMapper<StoreImage> {
}
