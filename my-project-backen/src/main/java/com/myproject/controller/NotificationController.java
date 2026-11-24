package com.myproject.controller;

import com.myproject.entity.RestBean;
import com.myproject.entity.vo.response.NotificationVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.service.NotificationService;
import com.myproject.utils.Const;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 消息通知接口（前缀 {@code /api/notification}，需要登录）。
 *
 * <p>通知由评论/回复/点赞/收藏以及管理端的置顶/锁定/屏蔽/禁言写入
 * {@code db_notification}（{@code type} ∈ comment|like|collect|system），
 * 这里只负责读取与标记已读，所有查询都带 {@code uid} 条件，天然只看得到自己的消息。
 */
@Validated
@RestController
@RequestMapping("/api/notification")
public class NotificationController {
    @Resource NotificationService service;

    /**
     * 分页消息列表（时间倒序）。
     *
     * <p>{@code size} 上限 50，防止前端传个大数字一次拖全表。
     */
    @GetMapping("/list")
    public RestBean<PageVO<NotificationVO>> list(@RequestAttribute(Const.ATTR_USER_ID) int uid,
                                                  @RequestParam(defaultValue="1") @Min(1) int page,
                                                  @RequestParam(defaultValue="10") @Min(1) @Max(50) int size) {
        return RestBean.success(service.list(uid, page, size));
    }

    /**
     * 未读数，给顶部铃铛的红点用。
     *
     * <p>包成 {@code {"count": n}} 而不是直接返回数字，方便以后加其他统计字段。
     */
    @GetMapping("/unread")
    public RestBean<Map<String, Long>> unread(@RequestAttribute(Const.ATTR_USER_ID) int uid) {
        return RestBean.success(Map.of("count", service.unreadCount(uid)));
    }

    /**
     * 标记单条已读（Service 内部会校验这条通知属于当前用户）。
     */
    @PostMapping("/read")
    public RestBean<Void> read(@RequestAttribute(Const.ATTR_USER_ID) int uid, @RequestBody @Valid IdRequest request) {
        service.markRead(uid, request.id());
        return RestBean.success();
    }

    /**
     * 一键全部已读：只更新当前用户 {@code is_read=0} 的行。
     */
    @PostMapping("/read-all")
    public RestBean<Void> readAll(@RequestAttribute(Const.ATTR_USER_ID) int uid) {
        service.markAllRead(uid);
        return RestBean.success();
    }

    /** {@code /read} 的请求体：{@code {"id": 通知 id}} */
    public record IdRequest(@Min(1) int id) {}
}
