package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.Announcement;
import com.myproject.entity.vo.request.AnnouncementSaveVO;
import com.myproject.entity.vo.response.AnnouncementVO;

/**
 * 论坛公告服务（帖子广场右上角卡片）。
 * <p>
 * 单行配置：{@code db_forum_announcement} 只维护 {@code id = 1} 一行，读用 {@code getById}、
 * 写用 {@code saveOrUpdate}，不要改成多行/列表（AGENTS.md 坑 32）。
 * 正文入库与读取都过 {@code ContentSanitizer}，判空按纯文本（空标签不算内容）。
 * 实现见 {@link com.myproject.service.impl.AnnouncementServiceImpl}。
 */
public interface AnnouncementService extends IService<Announcement> {
    /**
     * 当前公告（单行配置，没有记录时返回默认标题与空内容）
     */
    AnnouncementVO current();

    /**
     * 保存公告，返回 null 表示成功，否则是错误提示
     */
    String saveAnnouncement(AnnouncementSaveVO vo);
}
