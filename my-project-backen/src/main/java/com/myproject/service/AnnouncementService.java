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
     *
     * <p>返回而不是抛异常：公告只是首页一块装饰性卡片，库空了也不该让帖子列表打不开。
     * 正文是 sanitize 后的 HTML，前端直接 v-html 渲染。
     *
     * @return 公告视图对象，永不返回 {@code null}
     */
    AnnouncementVO current();

    /**
     * 保存公告，返回 null 表示成功，否则是错误提示
     *
     * <p>判空要按纯文本判断：{@code <p> </p>} 这种只有空标签的内容算「没填」，
     * 否则帖子上会出现一块看不见内容的空白卡片。标题上限 50 字由 VO 校验，
     * 时间字段用库里默认值，不要由前端传。
     *
     * @param vo 标题与富文本正文
     * @return {@code null} 成功；否则为「标题不能为空」「公告内容不能为空」等提示
     */
    String saveAnnouncement(AnnouncementSaveVO vo);
}
