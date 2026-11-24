package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Announcement;
import org.apache.ibatis.annotations.Mapper;

/**
 * 论坛公告表 {@code db_forum_announcement} 的数据访问层。
 *
 * <p>这张表只有一条记录（id 恒为 1），Service 侧统一用 {@code saveOrUpdate} 写入，
 * 不存在多行的情况，所以这里不需要任何自定义 SQL。
 */
@Mapper
public interface AnnouncementMapper extends BaseMapper<Announcement> {
}
