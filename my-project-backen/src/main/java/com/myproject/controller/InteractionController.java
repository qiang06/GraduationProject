package com.myproject.controller;

import com.myproject.entity.RestBean;
import com.myproject.entity.vo.response.TopicInteractionVO;
import com.myproject.service.InteractionService;
import com.myproject.utils.Const;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 帖子点赞/收藏接口（前缀 {@code /api/forum/interaction}，需要登录）。
 *
 * <p>三个方法都返回同一份 {@link TopicInteractionVO} 快照
 * （总数 + 当前用户是否已赞/已收藏），前端拿到后直接覆盖本地状态，不用再查一次。
 *
 * <p>注意类上的 {@code @Validated}：直接写在 {@code @RequestParam} 上的
 * {@code @Min(1)} 要靠它才会生效；{@code @RequestBody} 的 record 则另需 {@code @Valid}。
 */
@Validated
@RestController
@RequestMapping("/api/forum/interaction")
public class InteractionController {
    // 点赞/收藏的唯一业务入口：切换与计数都在这，Controller 只负责把它包成 RestBean
    @Resource InteractionService service;

    /**
     * 查点赞/收藏状态；帖子不存在返回 400「帖子不存在」。
     *
     * @param tid 帖子 id，@Min(1) 靠类上的 @Validated 生效
     * @param uid 由 JwtAuthorizeFilter 从 token 解析后写入 request attribute
     */
    @GetMapping
    public RestBean<TopicInteractionVO> interaction(@RequestParam @Min(1) int tid,
                                                     @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // 一次查询同时返回总数与「我是否已赞/已收藏」，前端不用再发两个请求
        TopicInteractionVO vo = service.getTopicInteraction(tid, uid);
        // null = 帖子不存在或已被删除；屏蔽帖也落在这个分支，对外不区分，避免泄露审核状态（坑 16）
        return vo == null ? RestBean.failure(400, "帖子不存在") : RestBean.success(vo);
    }

    /**
     * 切换点赞（已赞则取消）。只有「新增」时才给楼主发通知。
     *
     * @param request 只含帖子 id 的 JSON 体
     * @return 切换后的快照（新的点赞数与当前用户状态）
     */
    @PostMapping("/like")
    public RestBean<TopicInteractionVO> like(@RequestBody @Valid IdRequest request,
                                              @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // 切换语义：已赞则删、未赞则插；只有新增时才写 db_notification，取消不写，免得反复点赞刷爆楼主消息
        return RestBean.success(service.toggleLike(request.id(), uid));
    }

    /**
     * 切换收藏（已收藏则取消），语义与点赞对称。
     *
     * @param request 只含帖子 id 的 JSON 体
     * @return 切换后的快照（新的收藏数与当前用户状态）
     */
    @PostMapping("/collect")
    public RestBean<TopicInteractionVO> collect(@RequestBody @Valid IdRequest request,
                                                 @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        // 与点赞完全对称：返回同一个 VO 结构，前端可用同一段逻辑覆盖本地状态
        return RestBean.success(service.toggleCollect(request.id(), uid));
    }

    /** 两个 POST 的请求体：{@code {"id": 帖子 id}} */
    // 用 record 而不是 Map：字段固定、能挂 @Min；注意真正让 @Min 生效的是参数上的 @Valid
    public record IdRequest(@Min(1) int id) {}
}
