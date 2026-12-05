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
 * <p>
 * 之所以「读写两头都过滤」：库里可能留着旧版本或手工改过的脏数据，读侧再 sanitize 一次成本可以忽略
 * （公告每次只取一行），但能杜绝存储型 XSS 从历史数据漏到前端 {@code v-html}。
 * 该类刻意不写库缓存：公告读频率低（每次进帖子广场一次），缓存反而要处理失效，得不偿失。
 */
@Service
public class AnnouncementServiceImpl extends ServiceImpl<AnnouncementMapper, Announcement>
        implements AnnouncementService {

    /** 单行配置表，主键固定为 1 */
    private static final int SINGLETON_ID = 1;
    /** 还没配置过公告时的兜底标题（内容为空串，前端显示占位文案） */
    private static final String DEFAULT_TITLE = "论坛公告";

    /** jsoup 白名单过滤器：入库前存净化后的 HTML，读取时再净化一次兜住历史脏数据 */
    @Resource
    ContentSanitizer contentSanitizer;

    /** 读公告：库为空时返回标题兜底、内容为空的 VO，前端据此显示占位 */
    @Override
    public AnnouncementVO current() {
        // 单行配置直接用主键取，省掉 where 条件也让 SQL 走主键索引
        Announcement announcement = this.getById(SINGLETON_ID);
        // 有记录就按同名字段拷成 VO；没有记录时 new 空对象，免得调用方还要判 null
        AnnouncementVO vo = announcement == null
                // 首次部署（p7 脚本没跑或数据被清）时的兜底分支
                ? new AnnouncementVO()
                // 正常分支：asViewObject 只拷同名字段，实体里多出来的列不会漏给前端
                : announcement.asViewObject(AnnouncementVO.class);
        // 无论走哪个分支都把 id 补成 1：前端保存时据此判断是「更新」而不是「新增」
        vo.setId(SINGLETON_ID);
        // 标题为空（null 或纯空白）时用兜底标题，保证前端卡片标题一栏不出现空白
        if (vo.getTitle() == null || vo.getTitle().isBlank()) {
            // 常量写在类顶部，改文案不必进方法体
            vo.setTitle(DEFAULT_TITLE);
        }
        // 读取时再过滤一次：防历史脏数据，成本可以忽略
        vo.setContent(contentSanitizer.sanitize(vo.getContent()));
        // 返回给 Controller，最终由 RestBean 包成 JSON；前端用 v-html 渲染 content
        return vo;
    }

    /** 保存公告（管理员）：先 sanitize 再判空，成功返回 null，失败返回给前端看的文案 */
    @Override
    public String saveAnnouncement(AnnouncementSaveVO vo) {
        // 先净化再判空：顺序不能反，否则 <script> 会被当成「有内容」放过去
        String content = contentSanitizer.sanitize(vo.getContent());
        // 只发一堆空标签（<p>  </p>）也算空内容：按纯文本判断，否则公告会在页面上变成一片空白
        if (content == null || Jsoup.parse(content).text().isBlank()) {
            // 返回文案即失败，Controller 会转成 400；这里不抛异常，保持与本类其他失败的返回风格一致
            return "公告内容不能为空";
        }
        // 新建实体并手工塞 id=1：saveOrUpdate 据此决定 insert 还是 update，单行表的惯用写法
        Announcement announcement = new Announcement();
        // 主键固定 1，单行配置的唯一标识
        announcement.setId(SINGLETON_ID);
        // 标题去首尾空格再存，避免前端多敲的空格让卡片标题看起来偏右
        announcement.setTitle(vo.getTitle().trim());
        // 存净化后的 HTML，前端直接 v-html，不再做二次处理
        announcement.setContent(content);
        // 更新时间由服务端生成而不是信前端传值，前端时钟不准也不会写进库
        announcement.setUpdateTime(new Date());
        // id 已存在时 update、不存在时 insert，一条语句覆盖「首次配置」和「之后编辑」两种场景
        boolean ok = this.saveOrUpdate(announcement);
        // 成功返回 null；失败一般是数据库异常，提示管理员而不是把堆栈抛到前端
        return ok ? null : "保存失败，请联系管理员";
    }
}
