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
 *
 * <p>第二个坑是「别给自己发」：点赞、收藏、评论、回复在写通知前都先判断
 * 触发者与接收者是否为同一 uid，否则用户会被自己的操作刷屏。这条判断在 Service 层，
 * 不在本接口 —— 排查「为什么没收到通知」时先看那里。
 *
 * <p>第三个坑是「只增不删」：通知没有过期清理任务，库里的行数只涨不减，
 * 分页查询务必带 {@code ORDER BY time DESC} 并走 uid 索引，否则时间久了列表会变慢。
 */
@Mapper
public interface NotificationMapper extends BaseMapper<Notification> {
}
