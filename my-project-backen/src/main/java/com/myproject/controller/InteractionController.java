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
    @Resource InteractionService service;

    /**
     * 查点赞/收藏状态；帖子不存在返回 400「帖子不存在」。
     */
    @GetMapping
    public RestBean<TopicInteractionVO> interaction(@RequestParam @Min(1) int tid,
                                                     @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        TopicInteractionVO vo = service.getTopicInteraction(tid, uid);
        return vo == null ? RestBean.failure(400, "帖子不存在") : RestBean.success(vo);
    }

    /**
     * 切换点赞（已赞则取消）。只有「新增」时才给楼主发通知。
     */
    @PostMapping("/like")
    public RestBean<TopicInteractionVO> like(@RequestBody @Valid IdRequest request,
                                              @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        return RestBean.success(service.toggleLike(request.id(), uid));
    }

    /**
     * 切换收藏（已收藏则取消），语义与点赞对称。
     */
    @PostMapping("/collect")
    public RestBean<TopicInteractionVO> collect(@RequestBody @Valid IdRequest request,
                                                 @RequestAttribute(Const.ATTR_USER_ID) int uid) {
        return RestBean.success(service.toggleCollect(request.id(), uid));
    }

    /** 两个 POST 的请求体：{@code {"id": 帖子 id}} */
    public record IdRequest(@Min(1) int id) {}
}
