package com.myproject.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.Notice;
import com.myproject.entity.vo.request.NoticeSaveVO;
import com.myproject.entity.vo.response.NoticePreviewVO;
import com.myproject.entity.vo.response.NoticeVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.mapper.NoticeMapper;
import com.myproject.service.NoticeService;
import com.myproject.utils.ContentPreview;
import com.myproject.utils.ContentSanitizer;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;

/**
 * 教务通知实现（校园服务，纯本地数据）。
 *
 * <p>两点值得注意：
 * <ul>
 *   <li><b>正文一律过 {@link ContentSanitizer}</b>：写入前洗一次，读出来再洗一次，
 *       这样历史数据里的危险标签也不会被渲染；</li>
 *   <li><b>列表只给摘要</b>：{@link #listPublished} 用 {@link ContentPreview} 把正文截成
 *       100 字纯文本，避免一页十条富文本把响应撑大。</li>
 * </ul>
 */
@Service
public class NoticeServiceImpl extends ServiceImpl<NoticeMapper, Notice> implements NoticeService {

    @Resource
    ContentSanitizer contentSanitizer;

    @Resource
    ContentPreview contentPreview;

    /**
     * 用户端列表：置顶优先 + 发布时间倒序，正文替换成 100 字摘要。
     */
    @Override
    public PageVO<NoticePreviewVO> listPublished(int page, int size, String category, String keyword) {
        Page<Notice> result = this.page(new Page<>(page, size), wrapper(category, keyword));
        List<NoticePreviewVO> items = result.getRecords().stream().map(notice -> {
            NoticePreviewVO vo = notice.asViewObject(NoticePreviewVO.class);
            vo.setSummary(contentPreview.preview(notice.getContent(), 100));
            return vo;
        }).toList();
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /**
     * 通知详情：正文重新 sanitize 后再返回（前端 {@code v-html} 渲染）。
     */
    @Override
    public NoticeVO getDetail(int id) {
        Notice notice = this.getById(id);
        if (notice == null) return null;
        NoticeVO vo = notice.asViewObject(NoticeVO.class);
        vo.setContent(contentSanitizer.sanitize(notice.getContent()));
        return vo;
    }

    /**
     * 管理端列表：字段与用户端一致，但正文是完整内容（编辑时需要回填），同样过 sanitize。
     */
    @Override
    public PageVO<NoticeVO> listAdmin(int page, int size, String category, String keyword) {
        Page<Notice> result = this.page(new Page<>(page, size), wrapper(category, keyword));
        List<NoticeVO> items = result.getRecords().stream().map(notice -> {
            NoticeVO vo = notice.asViewObject(NoticeVO.class);
            vo.setContent(contentSanitizer.sanitize(notice.getContent()));
            return vo;
        }).toList();
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /**
     * 新增/编辑通知。
     *
     * <p>判空看的是 **sanitize 之后** 的正文：只填 {@code <p> </p>} 这类空标签会被拦下；
     * 新增时写入发布时间，编辑时保留原时间（不刷成当前时间）。
     * 发布单位没填默认「教务处」。
     */
    @Override
    public String saveNotice(NoticeSaveVO vo) {
        String content = contentSanitizer.sanitize(vo.getContent());
        if (content == null || content.isBlank()) {
            return "通知内容不能为空";
        }
        Notice notice;
        if (vo.getId() != null) {
            notice = this.getById(vo.getId());
            if (notice == null) return "通知不存在";
        } else {
            notice = new Notice();
            notice.setPublishTime(new Date());
        }
        notice.setTitle(vo.getTitle().trim());
        notice.setCategory(vo.getCategory().trim());
        notice.setContent(content);
        // db_notice.top 是 tinyint，VO 里是 Boolean
        notice.setTop(Boolean.TRUE.equals(vo.getTop()) ? 1 : 0);
        notice.setPublisher(StringUtils.hasText(vo.getPublisher()) ? vo.getPublisher().trim() : "教务处");
        boolean ok = vo.getId() == null ? this.save(notice) : this.updateById(notice);
        return ok ? null : "保存失败，请联系管理员";
    }

    /** 删除通知；行不存在算失败（提示「通知不存在」） */
    @Override
    public String deleteNotice(int id) {
        return this.removeById(id) ? null : "通知不存在";
    }

    /**
     * 置顶/取消置顶。
     *
     * <p>只更新 {@code top} 一列，不动其他字段；通知不存在时 {@code update} 返回 false。
     */
    @Override
    public String setTop(int id, boolean top) {
        boolean ok = this.update(new LambdaUpdateWrapper<Notice>()
                .eq(Notice::getId, id)
                .set(Notice::getTop, top ? 1 : 0));
        return ok ? null : "通知不存在";
    }

    /**
     * 公共查询条件：分类精确匹配、标题模糊匹配，排序为置顶 → 发布时间 → id 倒序。
     *
     * <p>{@code publishTime} 可能相同（批量导入），再加 id 倒序保证分页稳定。
     */
    private LambdaQueryWrapper<Notice> wrapper(String category, String keyword) {
        return new LambdaQueryWrapper<Notice>()
                .eq(StringUtils.hasText(category), Notice::getCategory, category)
                .like(StringUtils.hasText(keyword), Notice::getTitle, keyword)
                .orderByDesc(Notice::getTop)
                .orderByDesc(Notice::getPublishTime)
                .orderByDesc(Notice::getId);
    }
}
