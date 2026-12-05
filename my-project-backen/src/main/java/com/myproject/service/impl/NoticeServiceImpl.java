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
 *
 * <p>补充说明：学校没有开放教务接口，本类的数据全部由管理员在 {@code /admin/campus} 维护，
 * 所以这里既没有外部 HTTP 调用，也没有定时同步；继承 {@code ServiceImpl} 拿到基础 CRUD，
 * 自己只写「列表/详情/保存/置顶/删除」这五个业务动作，事务由单条 SQL 自身保证，
 * 不额外加 {@code @Transactional}（置顶只更新一列，失败也不存在半更新问题）。
 */
@Service
public class NoticeServiceImpl extends ServiceImpl<NoticeMapper, Notice> implements NoticeService {

    /** 富文本白名单清洗器：通知正文允许排版标签，写库前与出库后各洗一次，防止存储型 XSS */
    @Resource
    ContentSanitizer contentSanitizer;

    /** 正文摘要工具：把 HTML 正文压成定长纯文本，供列表页展示，避免列表里塞整篇富文本 */
    @Resource
    ContentPreview contentPreview;

    /**
     * 用户端列表：置顶优先 + 发布时间倒序，正文替换成 100 字摘要。
     * <p>总量很小（演示数据 6 条），因此不做缓存，直接打库；分页元信息由 MyBatis-Plus 的
     * {@link Page} 带出，与 SQL 的 count 天然一致。
     *
     * @param page     页码，从 1 开始，由 Controller 兜底修正非法值
     * @param size     每页条数，Service 不再二次限制
     * @param category 分类精确匹配，null 或纯空白表示不按分类过滤
     * @param keyword  标题模糊匹配，null 或纯空白表示不搜索
     * @return 摘要版分页结果，列表元素只含 summary 不含完整正文
     */
    @Override
    public PageVO<NoticePreviewVO> listPublished(int page, int size, String category, String keyword) {
        // 按公共条件查实体分页：此刻 content 整列也被捞上来了，下一步必须换成摘要，不能直接返回
        Page<Notice> result = this.page(new Page<>(page, size), wrapper(category, keyword));
        // 逐条把实体转成「预览 VO」：反射只拷同名字段，正文位置换成截断后的 summary
        List<NoticePreviewVO> items = result.getRecords().stream().map(notice -> {
            // 反射拷贝基础字段（id/title/category/publisher/publishTime/top）；NoticePreviewVO 没有 content，故自动跳过
            NoticePreviewVO vo = notice.asViewObject(NoticePreviewVO.class);
            // 截 100 字纯文本：列表卡片只显示两行摘要，富文本原样返回既费带宽又可能撑破布局
            vo.setSummary(contentPreview.preview(notice.getContent(), 100));
            // 交回 map，供 stream 汇总成列表
            return vo;
        }).toList();
        // 拼统一的分页结构：total 来自 count 查询、pages 由 size 与 total 算出，前端只认这一份
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /**
     * 通知详情：正文重新 sanitize 后再返回（前端 {@code v-html} 渲染）。
     * <p>即使写库时已经洗过，读出来仍要洗第二次：历史数据可能由旧版本白名单写入，
     * 或者有人直接改过数据库，这一层是渲染前的最后一道闸。
     *
     * @param id 通知主键
     * @return 详情 VO；记录不存在时返回 null，由 Controller 转成 400
     */
    @Override
    public NoticeVO getDetail(int id) {
        // 主键查询，通知是本地小表，且详情页访问频率低，不加缓存
        Notice notice = this.getById(id);
        // 可能被管理员删掉了：返回 null 而不是抛异常，让上层统一处理成「通知不存在」
        if (notice == null) return null;
        // 反射拷贝同名字段（title/category/publisher/publishTime/top 等）
        NoticeVO vo = notice.asViewObject(NoticeVO.class);
        // 正文重新过白名单：返回给前端的 HTML 必须已去掉 script/onerror/javascript: 之类
        vo.setContent(contentSanitizer.sanitize(notice.getContent()));
        // 交给 Controller 包 RestBean
        return vo;
    }

    /**
     * 管理端列表：字段与用户端一致，但正文是完整内容（编辑时需要回填），同样过 sanitize。
     * <p>这里不能像用户端那样截摘要，否则管理员点「编辑」看到的正文已经残缺，一保存就把原文覆盖掉了。
     *
     * @param page     页码，从 1 开始
     * @param size     每页条数
     * @param category 分类精确匹配，空表示全部
     * @param keyword  标题模糊匹配，空表示全部
     * @return 含完整（已清洗）正文的分页结果
     */
    @Override
    public PageVO<NoticeVO> listAdmin(int page, int size, String category, String keyword) {
        // 复用同一个 wrapper：用户端与管理端的筛选、排序规则必须完全一致，否则管理员看到的顺序会和用户不同
        Page<Notice> result = this.page(new Page<>(page, size), wrapper(category, keyword));
        // 逐条转完整 VO，正文保留全文供富文本编辑器回填
        List<NoticeVO> items = result.getRecords().stream().map(notice -> {
            // 反射拷贝同名字段
            NoticeVO vo = notice.asViewObject(NoticeVO.class);
            // 出库再洗一次：管理端编辑器直接把内容塞进 v-html，不清洗等于把库里的旧脏数据重新执行一遍
            vo.setContent(contentSanitizer.sanitize(notice.getContent()));
            // 交回 map
            return vo;
        }).toList();
        // 与用户端一致的分页结构
        return PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /**
     * 新增/编辑通知。
     *
     * <p>判空看的是 **sanitize 之后** 的正文：只填 {@code <p> </p>} 这类空标签会被拦下；
     * 新增时写入发布时间，编辑时保留原时间（不刷成当前时间）。
     * 发布单位没填默认「教务处」。
     *
     * @param vo 前端提交的表单：id 为空表示新增，非空表示编辑
     * @return null 表示成功；非 null 是给用户看的失败文案
     */
    @Override
    public String saveNotice(NoticeSaveVO vo) {
        // 先清洗再判断：只填 <p></p>、&nbsp; 这类「看起来有内容」的正文，洗完就是空串
        String content = contentSanitizer.sanitize(vo.getContent());
        // 用清洗后的结果判空（不是判原始入参），空白串也拦下，避免入库一条看不见内容的通知
        if (content == null || content.isBlank()) {
            // 返回文案而不是抛异常：Controller 统一把非 null 的返回值当 400 的 message
            return "通知内容不能为空";
        }
        // 先声明、后按 id 分叉：新增与编辑复用后面的字段赋值代码
        Notice notice;
        if (vo.getId() != null) {
            // 带 id = 编辑：先取出原记录，这样 publishTime 保持入库时的值，不会因为改标题而变成「刚刚发布」
            notice = this.getById(vo.getId());
            // 记录已被删除（或前端传了野 id）：直接失败，避免 updateById 影响 0 行却回报成功
            if (notice == null) return "通知不存在";
        } else {
            // 不带 id = 新增：只有这条分支写发布时间
            notice = new Notice();
            notice.setPublishTime(new Date());
        }
        // 标题去首尾空格：前端已用 @NotBlank 校验非空，这里只做格式收敛，防止排序/搜索被空格干扰
        notice.setTitle(vo.getTitle().trim());
        // 分类也是自由文本（不是外键），trim 后空串在 wrapper 里等于「不过滤」
        notice.setCategory(vo.getCategory().trim());
        // 入库写清洗后的 HTML，而不是 vo 里的原始字符串
        notice.setContent(content);
        // db_notice.top 是 tinyint，VO 里是 Boolean
        notice.setTop(Boolean.TRUE.equals(vo.getTop()) ? 1 : 0);
        // 发布单位没填（null 或纯空白）时兜底「教务处」，否则列表上会出现空白署名，截图不好看
        notice.setPublisher(StringUtils.hasText(vo.getPublisher()) ? vo.getPublisher().trim() : "教务处");
        // 新增走 save、编辑走 updateById，两者都返回「影响行数 > 0」
        boolean ok = vo.getId() == null ? this.save(notice) : this.updateById(notice);
        // 成功返回 null（Controller 直接 200），失败给一句兜底提示，不把 SQL 细节暴露给前端
        return ok ? null : "保存失败，请联系管理员";
    }

    /** 删除通知；行不存在算失败（提示「通知不存在」） */
    @Override
    public String deleteNotice(int id) {
        // removeById 返回是否真的删掉行：false 说明 id 不存在，也可能是被别人并发删掉了，都按「不存在」提示
        return this.removeById(id) ? null : "通知不存在";
    }

    /**
     * 置顶/取消置顶。
     *
     * <p>只更新 {@code top} 一列，不动其他字段；通知不存在时 {@code update} 返回 false。
     */
    @Override
    public String setTop(int id, boolean top) {
        // 用 UpdateWrapper 只 set top 一列：避免整实体回写，也就不会覆盖别人刚改过的标题/正文
        boolean ok = this.update(new LambdaUpdateWrapper<Notice>()
                // 主键条件，保证只命中一条
                .eq(Notice::getId, id)
                // Boolean 转 tinyint：true → 1，false → 0
                .set(Notice::getTop, top ? 1 : 0));
        // 影响 0 行 = 主键不存在，明确提示而不是静默成功（管理端按钮才知道该刷新列表）
        return ok ? null : "通知不存在";
    }

    /**
     * 公共查询条件：分类精确匹配、标题模糊匹配，排序为置顶 → 发布时间 → id 倒序。
     *
     * <p>{@code publishTime} 可能相同（批量导入），再加 id 倒序保证分页稳定。
     *
     * @param category 分类，null 或纯空白时该条件不参与拼接
     * @param keyword  标题关键词，null 或纯空白时该条件不参与拼接
     * @return 可复用的查询条件对象
     */
    private LambdaQueryWrapper<Notice> wrapper(String category, String keyword) {
        // 链式构造：eq/like 的第一个布尔参数就是「条件开关」，为 false 时整段条件不拼进 SQL
        return new LambdaQueryWrapper<Notice>()
                // 分类精确匹配：hasText 为 false（null/空串/纯空格）时整段跳过，等于不限分类
                .eq(StringUtils.hasText(category), Notice::getCategory, category)
                // 标题模糊匹配，实际拼成 LIKE '%keyword%'；关键词为空则不做搜索
                .like(StringUtils.hasText(keyword), Notice::getTitle, keyword)
                // 置顶优先：top=1 排在前面，这是教务通知列表最重要的可见性保证
                .orderByDesc(Notice::getTop)
                // 其次按发布时间倒序，新通知靠前
                .orderByDesc(Notice::getPublishTime)
                // 同一秒批量导入的记录时间完全相同，最后用 id 倒序兜底，保证分页不会重复或丢行
                .orderByDesc(Notice::getId);
    }
}
