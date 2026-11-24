package com.myproject.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.Announcement;
import com.myproject.entity.vo.request.AnnouncementSaveVO;
import com.myproject.entity.vo.response.AnnouncementVO;
import com.myproject.mapper.AnnouncementMapper;
import com.myproject.service.AnnouncementService;
import com.myproject.utils.ContentSanitizer;
import jakarta.annotation.Resource;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;

import java.util.Date;

/**
 * 论坛公告实现。
 * <p>
 * 单行配置：表里只有 {@code id=1} 一行，读用 {@code getById}、写用 {@code saveOrUpdate}，
 * 不要改成多行/列表（见坑 32）。内容入库和读取都过 {@link ContentSanitizer}，
 * 判空按纯文本判断，空标签不算内容。
 */
@Service
public class AnnouncementServiceImpl extends ServiceImpl<AnnouncementMapper, Announcement>
        implements AnnouncementService {

    /** 单行配置表，主键固定为 1 */
    private static final int SINGLETON_ID = 1;
    /** 还没配置过公告时的兜底标题（内容为空串，前端显示占位文案） */
    private static final String DEFAULT_TITLE = "论坛公告";

    @Resource
    ContentSanitizer contentSanitizer;

    /** 读公告：库为空时返回标题兜底、内容为空的 VO，前端据此显示占位 */
    @Override
    public AnnouncementVO current() {
        Announcement announcement = this.getById(SINGLETON_ID);
        AnnouncementVO vo = announcement == null
                ? new AnnouncementVO()
                : announcement.asViewObject(AnnouncementVO.class);
        vo.setId(SINGLETON_ID);
        if (vo.getTitle() == null || vo.getTitle().isBlank()) {
            vo.setTitle(DEFAULT_TITLE);
        }
        // 读取时再过滤一次：防历史脏数据，成本可以忽略
        vo.setContent(contentSanitizer.sanitize(vo.getContent()));
        return vo;
    }

    /** 保存公告（管理员）：先 sanitize 再判空，成功返回 null，失败返回给前端看的文案 */
    @Override
    public String saveAnnouncement(AnnouncementSaveVO vo) {
        String content = contentSanitizer.sanitize(vo.getContent());
        // 只发一堆空标签（<p>  </p>）也算空内容：按纯文本判断，否则公告会在页面上变成一片空白
        if (content == null || Jsoup.parse(content).text().isBlank()) {
            return "公告内容不能为空";
        }
        Announcement announcement = new Announcement();
        announcement.setId(SINGLETON_ID);
        announcement.setTitle(vo.getTitle().trim());
        announcement.setContent(content);
        announcement.setUpdateTime(new Date());
        boolean ok = this.saveOrUpdate(announcement);
        return ok ? null : "保存失败，请联系管理员";
    }
}
