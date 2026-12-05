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
 *
 * <p>权限上没有任何「管理员查别人消息」的入口，所以这里不区分角色：
 * 当前用户 id 一律从 {@code request.attribute("userId")} 取（由 {@code JwtAuthorizeFilter} 写入），
 * 绝不从请求参数取，否则前端传别人的 id 就能越权读消息。
 *
 * <p>类上加 {@code @Validated} 是为了让方法参数上的 {@code @Min/@Max} 生效 ——
 * 这是 Spring 的「方法参数校验」，不加注解这些约束会被静默忽略（分页参数就没了上限保护）。
 */
@Validated
@RestController
@RequestMapping("/api/notification")
public class NotificationController {
    /** 通知业务层：所有 SQL 都在 Service 里，Controller 只做参数与响应包装 */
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
        // 直接把 uid 作为查询条件透传，Service 内部再按 time 倒序分页；返回值已转成 VO（read 字段由 Service 手动 set）
        return RestBean.success(service.list(uid, page, size));
    }

    /**
     * 未读数，给顶部铃铛的红点用。
     *
     * <p>包成 {@code {"count": n}} 而不是直接返回数字，方便以后加其他统计字段。
     */
    @GetMapping("/unread")
    public RestBean<Map<String, Long>> unread(@RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // Map.of 生成不可变单键 Map，正好满足「只读、固定结构」的需求；值为 long 是因为 service 返回 long
        return RestBean.success(Map.of("count", service.unreadCount(uid)));
    }

    /**
     * 标记单条已读（Service 内部会校验这条通知属于当前用户）。
     */
    @PostMapping("/read")
    public RestBean<Void> read(@RequestAttribute(Const.ATTR_USER_ID) int uid, @RequestBody @Valid IdRequest request) {
        // 把 uid 一起传下去，Service 的 UPDATE 语句才能带上 uid 条件，防止改到别人的通知
        service.markRead(uid, request.id());
        // 标记已读没有返回数据，用空成功响应；前端只 toast 一句「已读」
        return RestBean.success();
    }

    /**
     * 一键全部已读：只更新当前用户 {@code is_read=0} 的行。
     */
    @PostMapping("/read-all")
    public RestBean<Void> readAll(@RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // 一条 UPDATE ... WHERE uid=? AND is_read=0，已读的行不重复写，避免无谓的行锁
        service.markAllRead(uid);
        // 无返回体，前端拿到 code=200 后刷新列表与未读红点
        return RestBean.success();
    }

    /** {@code /read} 的请求体：{@code {"id": 通知 id}} */
    public record IdRequest(@Min(1) int id) {}
}
