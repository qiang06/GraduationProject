package com.myproject.controller.admin;

import com.myproject.entity.RestBean;
import com.myproject.entity.dto.Topic;
import com.myproject.entity.vo.request.TopicTypeCreateVO;
import com.myproject.entity.vo.request.TopicTypeUpdateVO;
import com.myproject.entity.vo.request.AnnouncementSaveVO;
import com.myproject.entity.vo.response.AnnouncementVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.entity.vo.response.TopicPreviewVO;
import com.myproject.service.NotificationService;
import com.myproject.service.AnnouncementService;
import com.myproject.service.TopicPostService;
import com.myproject.utils.ControllerUtils;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 论坛管理端接口（{@code /api/admin/forum/**}，由 SecurityConfiguration 限制为 {@code ROLE_admin}）。
 * <p>
 * 覆盖四块：帖子（列表/删除/置顶/锁定/屏蔽/改分类）、分类 CRUD、论坛公告。
 * 帖子相关接口会把匿名帖的真实作者也返回出来（审核需要，见 AGENTS.md 坑 17）。
 * <p>
 * 请求体沿用两种命名：帖子状态类接口用 {@code {tid, status}}，删除/分类接口用 {@code {id}}，
 * 前端已经按这个写的，改名要同步改 {@code net/api/admin.js}。
 */
@Validated
@RestController
@RequestMapping("/api/admin/forum")
public class ForumAdminController {

    @Resource
    TopicPostService service;

    @Resource
    ControllerUtils utils;

    @Resource
    NotificationService notificationService;

    @Resource
    AnnouncementService announcementService;

    /** 全部帖子分页（含被屏蔽的帖子，作者不匿名），keyword 模糊匹配标题 */
    @GetMapping("/list")
    public RestBean<PageVO<TopicPreviewVO>> list(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                  @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
                                                  @RequestParam(required = false) String keyword) {
        return RestBean.success(service.listAllTopics(page, size, keyword));
    }

    /** 管理员删帖：走 adminDeleteTopic，会级联清评论与互动，不走作者校验 */
    @PostMapping("/delete")
    public RestBean<Void> delete(@RequestBody @Valid IdRequest body) {
        service.adminDeleteTopic(body.id());
        return RestBean.success();
    }

    /** 置顶/取消置顶；只有「开启」才通知作者，取消时静默，避免刷屏 */
    @PostMapping("/top")
    public RestBean<Void> top(@RequestBody @Valid StatusRequest body) {
        boolean enabled = Boolean.TRUE.equals(body.status());
        service.setTopicTop(body.tid(), enabled);
        if (enabled) {
            notifyTopic(body.tid(), "帖子被置顶", "你的帖子已被管理员置顶");
        }
        return RestBean.success();
    }

    /** 锁定/解锁：锁定的帖子作者也不能编辑、任何人不能评论（坑 16） */
    @PostMapping("/locked")
    public RestBean<Void> locked(@RequestBody @Valid StatusRequest body) {
        boolean enabled = Boolean.TRUE.equals(body.status());
        service.setTopicLocked(body.tid(), enabled);
        if (enabled) {
            notifyTopic(body.tid(), "帖子被锁定", "你的帖子已被管理员锁定，暂时不能评论和编辑");
        }
        return RestBean.success();
    }

    /** 屏蔽/取消屏蔽：普通列表、收藏、置顶都会排除 invisible=1；详情对非作者变成「帖子不存在」 */
    @PostMapping("/invisible")
    public RestBean<Void> invisible(@RequestBody @Valid StatusRequest body) {
        boolean enabled = Boolean.TRUE.equals(body.status());
        service.setTopicInvisible(body.tid(), enabled);
        if (enabled) {
            notifyTopic(body.tid(), "帖子被屏蔽", "你的帖子已被管理员屏蔽，普通用户暂时看不到");
        }
        return RestBean.success();
    }

    /** 管理端操作后给帖子作者留一条站内消息；屏蔽/锁定/置顶都只在实际开启时通知 */
    private void notifyTopic(int tid, String title, String content) {
        Topic topic = service.getById(tid);
        if (topic != null && topic.getUid() != null) {
            notificationService.create(topic.getUid(), title, content, "system", "/index/topic/" + tid);
        }
    }

    /** 改帖子分类（分类必须已存在） */
    @PostMapping("/change-type")
    public RestBean<Void> changeType(@RequestBody @Valid ChangeTypeRequest body) {
        return utils.messageHandle(() -> service.changeTopicType(body.tid(), body.type()));
    }

    /** 新建分类：code 创建后不可改，重名/重 code 由 Service 返回文案 */
    @PostMapping("/type/create")
    public RestBean<Void> createType(@RequestBody @Valid TopicTypeCreateVO vo) {
        return utils.messageHandle(() -> service.createTopicType(vo));
    }

    /** 修改分类（name/desc/color/匿名开关；code 不在可改范围内） */
    @PostMapping("/type/update")
    public RestBean<Void> updateType(@RequestBody @Valid TopicTypeUpdateVO vo) {
        return utils.messageHandle(() -> service.updateTopicType(vo));
    }

    /** 删除分类：分类下还有帖子时 Service 会拒绝（坑 17） */
    @PostMapping("/type/delete")
    public RestBean<Void> deleteType(@RequestBody @Valid IdRequest body) {
        return utils.messageHandle(() -> service.deleteTopicType(body.id()));
    }

    // ==================== 论坛公告 ====================

    /** 读论坛公告（单行配置 id=1，内容为 sanitize 后的 HTML，坑 32） */
    @GetMapping("/announcement")
    public RestBean<AnnouncementVO> announcement() {
        return RestBean.success(announcementService.current());
    }

    /** 存论坛公告：saveOrUpdate 单行；正文按纯文本判空，只有空标签会被拒 */
    @PostMapping("/announcement")
    public RestBean<Void> saveAnnouncement(@RequestBody @Valid AnnouncementSaveVO vo) {
        return utils.messageHandle(() -> announcementService.saveAnnouncement(vo));
    }

    /** 删除类/按 id 定位的请求体 */
    public record IdRequest(@NotNull @Min(1) Integer id) {
    }

    /** 帖子状态类请求体：tid + status（true = 开启该状态） */
    public record StatusRequest(@NotNull @Min(1) Integer tid,
                                @NotNull Boolean status) {
    }

    /** 改分类请求体：tid 与目标分类 id */
    public record ChangeTypeRequest(@NotNull @Min(1) Integer tid,
                                    @NotNull @Min(1) Integer type) {
    }
}
