package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Notification;
import org.apache.ibatis.annotations.Mapper;

/**
 * 站内通知表 {@code db_notification} 的数据访问层。
 *
 * <p>按 {@code uid} 查列表、按 {@code uid + is_read} 统计未读数、批量标记已读，
 * 全部用 {@link BaseMapper} 完成。
 *
 * <p>坑：实体的已读字段必须命名为 {@code isRead}，交给 MyBatis-Plus 映射成
 * {@code is_read}；若直接命名 {@code read}，生成的列别名会撞上 MySQL 保留字 READ 而报错。
 */
@Mapper
public interface NotificationMapper extends BaseMapper<Notification> {
}
