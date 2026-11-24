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
 */
public interface NoticeService extends IService<Notice> {

    /**
     * 用户端分页列表（置顶优先，时间倒序）。
     *
     * @param page     页码
     * @param size     每页条数
     * @param category 可选分类筛选
     * @param keyword  可选标题关键字
     * @return 分页结果，正文被截成摘要
     */
    PageVO<NoticePreviewVO> listPublished(int page, int size, String category, String keyword);

    /**
     * 通知详情，正文为 sanitize 后的 HTML。
     *
     * @param id 通知 id
     * @return 详情对象；不存在时返回 {@code null}
     */
    NoticeVO getDetail(int id);

    /**
     * 管理端分页列表（含未发布/全部字段）。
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
     * @param vo 通知内容，正文会过 {@code ContentSanitizer}
     * @return 成功返回 {@code null}，失败返回错误提示
     */
    String saveNotice(NoticeSaveVO vo);

    /**
     * 删除通知。
     *
     * @param id 通知 id
     * @return 成功返回 {@code null}，失败返回错误提示
     */
    String deleteNotice(int id);

    /**
     * 设置／取消置顶。
     *
     * @param id  通知 id
     * @param top true 置顶，false 取消
     * @return 成功返回 {@code null}，失败返回错误提示
     */
    String setTop(int id, boolean top);
}
