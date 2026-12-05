package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.Notice;
import com.myproject.entity.vo.request.NoticeSaveVO;
import com.myproject.entity.vo.response.NoticePreviewVO;
import com.myproject.entity.vo.response.NoticeVO;
import com.myproject.entity.vo.response.PageVO;

/**
 * 教务通知的业务接口（校园服务，管理员本地维护，非实时对接学校系统）。
 *
 * <p>列表页只返回摘要（{@link NoticePreviewVO}，不含正文）以减小响应体积，
 * 详情页才取完整正文；排序规则为置顶优先、发布时间倒序。
 *
 * <p>调用方：用户端 {@code CampusController}（{@code /api/campus/notices}、{@code /notices/{id}}），
 * 管理端 {@code CampusAdminController}（{@code /api/admin/campus/notices} 及 {@code save/delete/top}）。
 * 本层不判权限，谁能读写由 URL 前缀决定。
 *
 * <p>事务与缓存边界：不加 {@code @Transactional}——保存、删除、置顶都是单表单行写
 * （置顶只 {@code set top}，不存在半更新），失败最多影响 0 行；也不加缓存，通知由管理员偶尔发布，
 * 读量小、又必须「发完立刻能看见」，加缓存的失效成本高于收益。
 *
 * <p>XSS 边界：正文在写入前洗一次、每次读出后再洗一次，两侧都过 {@code ContentSanitizer} 白名单；
 * 因此新增标签必须同时改白名单，否则会被静默剥掉（坑 5）。列表的摘要不是截字符串，
 * 而是先把 HTML 压成纯文本再截断（{@code ContentPreview}），避免把半个标签截给前端。
 */
public interface NoticeService extends IService<Notice> {

    /**
     * 用户端分页列表（置顶优先，时间倒序）。
     *
     * <p>排序由 SQL 完成（{@code top DESC, publish_time DESC}），Service 与前端都不再二次排序；
     * {@code category} 是精确匹配，{@code keyword} 只匹配标题（不搜正文，避免把摘要外的内容也查出来）。
     *
     * @param page     页码
     * @param size     每页条数
     * @param category 可选分类筛选
     * @param keyword  可选标题关键字
     * @return 分页结果，正文被截成摘要；没有数据时列表为空、{@code total} 为 0
     */
    PageVO<NoticePreviewVO> listPublished(int page, int size, String category, String keyword);

    /**
     * 通知详情，正文为 sanitize 后的 HTML。
     *
     * <p>出库仍要再洗一次：库里可能存着旧版本白名单写进去的内容，或有人直接改过数据库。
     * 这是前端 {@code v-html} 渲染前的最后一道闸，别为了「省一次解析」去掉。
     *
     * @param id 通知 id
     * @return 详情对象；不存在时返回 {@code null}
     */
    NoticeVO getDetail(int id);

    /**
     * 管理端分页列表（含未发布/全部字段）。
     *
     * <p>与用户端共用同一套筛选与排序条件，唯一区别是正文不截断——管理员点「编辑」要回填全文，
     * 若也截成摘要，一保存就把原文覆盖成残篇。
     *
     * @param page     页码
     * @param size     每页条数
     * @param category 可选分类
     * @param keyword  可选关键字
     * @return 分页结果
     */
    PageVO<NoticeVO> listAdmin(int page, int size, String category, String keyword);

    /**
     * 新增或修改通知（{@code vo.id} 为空是新增）。
     *
     * <p>判空看的是<b>清洗之后</b>的正文：只填 {@code <p> </p>} 或 {@code &nbsp;} 会被判为没有内容。
     * 发布时间只在新增时写入，编辑时保留原值（不刷成当前时间，否则列表顺序会被编辑动作打乱）；
     * 发布单位留空时默认「教务处」。
     *
     * @param vo 通知内容，正文会过 {@code ContentSanitizer}
     * @return 成功返回 {@code null}，失败返回错误提示
     */
    String saveNotice(NoticeSaveVO vo);

    /**
     * 删除通知。
     *
     * <p>物理删除，单行 {@code removeById}；通知没有评论、没有附件，不需要级联清理。
     *
     * @param id 通知 id
     * @return 成功返回 {@code null}，失败返回错误提示
     */
    String deleteNotice(int id);

    /**
     * 设置／取消置顶。
     *
     * <p>置顶影响的是列表顺序而非可见性，所以没有独立的「排序权重」字段，多个置顶之间再按发布时间倒序。
     * 只更新 {@code top} 一列，不影响其他字段与其他管理员同时在改的内容。
     *
     * @param id  通知 id
     * @param top true 置顶，false 取消
     * @return 成功返回 {@code null}，失败返回错误提示
     */
    String setTop(int id, boolean top);
}
