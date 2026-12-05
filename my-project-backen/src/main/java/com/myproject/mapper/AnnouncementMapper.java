package com.myproject.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.myproject.entity.dto.Announcement;
import org.apache.ibatis.annotations.Mapper;

/**
 * 论坛公告表 {@code db_forum_announcement} 的数据访问层。
 *
 * <p>这张表只有一条记录（id 恒为 1），Service 侧统一用 {@code saveOrUpdate} 写入，
 * 不存在多行的情况，所以这里不需要任何自定义 SQL。
 *
 * <p>调用方：{@code AnnouncementServiceImpl.current()} 用 {@code getById(1)} 读，
 * {@code saveAnnouncement()} 用 {@code saveOrUpdate} 写（id 为空就当 1 处理）。
 * 单行是<b>刻意的设计</b>而不是偷懒：公告只有一份，用 id 固定可以省掉「取最新一条」的排序与并发歧义
 * （AGENTS.md 坑 32）。
 *
 * <p>正文是富文本，进库前和读出后都要过 {@code ContentSanitizer}；
 * 判断「有没有内容」要按纯文本判断，光有一对空标签不算填了内容。
 */
@Mapper
public interface AnnouncementMapper extends BaseMapper<Announcement> {
}
