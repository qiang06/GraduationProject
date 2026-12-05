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
 * <p>
 * 本类只做「入口 + 参数校验 + 组装响应」，业务规则（能不能删、code 是否重复）全在 TopicPostService 里。
 * 校验失败与业务失败最终都表现为 code=400，由 utils.messageHandle 与 ValidationController 统一负责。
 */
// 类级 @Validated 是必须的：query 参数上的 @Min/@Max 只在带 @Validated 的 Bean 上才会被校验，
// 去掉它参数校验会静默失效（请求体上的 @Valid 不受影响，两者走的是不同异常）
@Validated
@RestController
@RequestMapping("/api/admin/forum")
public class ForumAdminController {

    /** 帖子主业务入口：列表、删除、置顶/锁定/屏蔽、改分类、分类 CRUD 全在这里 */
    @Resource
    TopicPostService service;

    /** 把 Service 返回的失败文案 / 抛出的业务异常统一翻译成 RestBean，避免每处写 try-catch */
    @Resource
    ControllerUtils utils;

    /** 给作者写站内信；管理端的置顶/锁定/屏蔽通知都复用这张普通通知表（type=system） */
    @Resource
    NotificationService notificationService;

    /** 论坛公告（单行配置 id=1）的读写 */
    @Resource
    AnnouncementService announcementService;

    /** 全部帖子分页（含被屏蔽的帖子，作者不匿名），keyword 模糊匹配标题 */
    // 管理端必须能看到 invisible=1 的帖子，否则屏蔽之后就再也找不到、无法恢复；
    // 同理作者信息不做匿名处理（审核要知道是谁发的）。
    // 参数：page 页码，从 1 开始；size 每页条数 1~50（上限挡一次拉全表）；keyword 为空时不过滤
    // 返回：PageVO<TopicPreviewVO>，元素字段与列表卡片一致
    @GetMapping("/list")
    public RestBean<PageVO<TopicPreviewVO>> list(@RequestParam(defaultValue = "1") @Min(1) int page,
                                                  @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size,
                                                  @RequestParam(required = false) String keyword) {
        // 参数已由注解校验过边界，这里原样透传；包装成 RestBean 由全局统一响应约定处理
        return RestBean.success(service.listAllTopics(page, size, keyword));
    }

    /** 管理员删帖：走 adminDeleteTopic，会级联清评论与互动，不走作者校验 */
    // 与作者删帖的区别只有「跳过归属判断」，级联范围一致——不然评论区会留下指向不存在帖子的孤儿数据。
    // @param body 只带 id 的请求体，id 必须 ≥1
    // @return 无数据的成功响应（前端只看 code）
    @PostMapping("/delete")
    public RestBean<Void> delete(@RequestBody @Valid IdRequest body) {
        // 先落库删（含评论、点赞、收藏），Service 内部失败会抛异常，由 ValidationController 兜成 400
        service.adminDeleteTopic(body.id());
        // 删除没有业务返回值，统一给 200 让前端按 code 判成功
        return RestBean.success();
    }

    /** 置顶/取消置顶；只有「开启」才通知作者，取消时静默，避免刷屏 */
    // 管理员点两下就会产生两条消息，所以取消方向刻意不发通知。
    // @param body tid + status（true = 置顶）
    // @return 无数据的成功响应
    @PostMapping("/top")
    public RestBean<Void> top(@RequestBody @Valid StatusRequest body) {
        // status 是 Boolean 包装类型，理论上可能为 null：用 TRUE.equals 判等，避免拆箱 NPE
        boolean enabled = Boolean.TRUE.equals(body.status());
        // 状态先落库：通知只是附属动作，不能因为发通知失败就把置顶回滚
        service.setTopicTop(body.tid(), enabled);
        if (enabled) {
            // 仅置顶时通知；跳转地址由 notifyTopic 拼成帖子详情页
            notifyTopic(body.tid(), "帖子被置顶", "你的帖子已被管理员置顶");
        }
        // 两种方向都返回成功，前端只需刷新列表
        return RestBean.success();
    }

    /** 锁定/解锁：锁定的帖子作者也不能编辑、任何人不能评论（坑 16） */
    // 锁定是可逆的软操作，不删数据，只是把写入口关掉，所以不需要二次确认。
    // @param body tid + status（true = 锁定）
    // @return 无数据的成功响应
    @PostMapping("/locked")
    public RestBean<Void> locked(@RequestBody @Valid StatusRequest body) {
        // 同 top：包装类型判等，避免 null 拆箱异常
        boolean enabled = Boolean.TRUE.equals(body.status());
        // 先改状态再补通知，保证主业务一定生效
        service.setTopicLocked(body.tid(), enabled);
        if (enabled) {
            // 解除锁定时不打扰作者，避免同一帖子反复收到消息
            notifyTopic(body.tid(), "帖子被锁定", "你的帖子已被管理员锁定，暂时不能评论和编辑");
        }
        // 锁定与解锁共用同一个接口，用 status 区分方向
        return RestBean.success();
    }

    /** 屏蔽/取消屏蔽：普通列表、收藏、置顶都会排除 invisible=1；详情对非作者变成「帖子不存在」 */
    // 屏蔽比锁定更彻底——对普通用户而言帖子等于消失，但数据还在，管理员可随时恢复。
    // @param body tid + status（true = 屏蔽）
    // @return 无数据的成功响应
    @PostMapping("/invisible")
    public RestBean<Void> invisible(@RequestBody @Valid StatusRequest body) {
        // 同为 Boolean 字段，用常量在前判等防止 null 被拆箱
        boolean enabled = Boolean.TRUE.equals(body.status());
        // 先落库屏蔽位，前台查询会在 SQL 层过滤掉它
        service.setTopicInvisible(body.tid(), enabled);
        if (enabled) {
            // 屏蔽生效才通知，让作者知道帖子不是被系统吞了
            notifyTopic(body.tid(), "帖子被屏蔽", "你的帖子已被管理员屏蔽，普通用户暂时看不到");
        }
        // 恢复可见同样静默，不额外发消息
        return RestBean.success();
    }

    /** 管理端操作后给帖子作者留一条站内消息；屏蔽/锁定/置顶都只在实际开启时通知 */
    // 帖子可能刚被作者删掉，所以回查结果与 uid 都要判空：查不到就静默跳过。
    // 这个方法是「尽力而为」的旁路动作，绝不能让它把已经成功的置顶/锁定操作搞成 500。
    // @param tid     帖子 id
    // @param title   消息标题，消息列表里直接显示
    // @param content 消息正文
    private void notifyTopic(int tid, String title, String content) {
        // 回查帖子只为拿作者 uid，管理端请求体里只有 tid，没有 uid
        Topic topic = service.getById(tid);
        if (topic != null && topic.getUid() != null) {
            // type 固定 system：前端用系统消息样式渲染；最后一个参数是点击跳转的站内路径
            notificationService.create(topic.getUid(), title, content, "system", "/index/topic/" + tid);
        }
    }

    /** 改帖子分类（分类必须已存在） */
    // 交给 messageHandle 包一层：分类不存在时 Service 返回失败文案而不是抛异常。
    // @param body tid + 目标分类 id
    // @return 成功，或带业务提示的 400
    @PostMapping("/change-type")
    public RestBean<Void> changeType(@RequestBody @Valid ChangeTypeRequest body) {
        // 用 lambda 延迟执行：messageHandle 负责捕获业务异常并转成 400 文案
        return utils.messageHandle(() -> service.changeTopicType(body.tid(), body.type()));
    }

    /** 新建分类：code 创建后不可改，重名/重 code 由 Service 返回文案 */
    // code 是前端按分类名做 SEO 式跳转用的稳定标识（如 lost / confession），改了就断链接。
    // @param vo 分类名、code、颜色、是否匿名等字段
    // @return 成功，或带业务提示的 400
    @PostMapping("/type/create")
    public RestBean<Void> createType(@RequestBody @Valid TopicTypeCreateVO vo) {
        // 唯一性、code 格式这些业务校验都在 Service 里，Controller 不重复判断
        return utils.messageHandle(() -> service.createTopicType(vo));
    }

    /** 修改分类（name/desc/color/匿名开关；code 不在可改范围内） */
    // 匿名开关一改，该分类下已有帖子在列表里的 uid 展示会立即变化（不是复制 uid，而是查询时按分类判断）。
    // @param vo 带 id 的分类更新请求
    // @return 成功，或带业务提示的 400
    @PostMapping("/type/update")
    public RestBean<Void> updateType(@RequestBody @Valid TopicTypeUpdateVO vo) {
        // 空字段按「不修改」处理还是「置空」由 Service 决定，这里只做转发
        return utils.messageHandle(() -> service.updateTopicType(vo));
    }

    /** 删除分类：分类下还有帖子时 Service 会拒绝（坑 17） */
    // 不做级联删除帖子的原因是帖子数量可能很大，误删无法恢复；先让管理员把帖子迁走更安全。
    // @param body 分类 id
    // @return 成功，或带业务提示的 400
    @PostMapping("/type/delete")
    public RestBean<Void> deleteType(@RequestBody @Valid IdRequest body) {
        // 引用计数检查在 Service 内完成，命中时返回「该分类下还有帖子」之类文案
        return utils.messageHandle(() -> service.deleteTopicType(body.id()));
    }

    // ==================== 论坛公告 ====================

    /** 读论坛公告（单行配置 id=1，内容为 sanitize 后的 HTML，坑 32） */
    // 管理端也要走同样接口拿原始内容回填编辑器；前台另有 /api/forum/announcement 公开可读。
    // @return 公告标题、正文与更新时间；表为空时 Service 会给出空对象而不是 null
    @GetMapping("/announcement")
    public RestBean<AnnouncementVO> announcement() {
        // current() 内部按 id=1 查询，并在读取时再过一次白名单，防止库里被人直接塞脚本
        return RestBean.success(announcementService.current());
    }

    /** 存论坛公告：saveOrUpdate 单行；正文按纯文本判空，只有空标签会被拒 */
    // 判空不能只看字符串长度：富文本编辑器会把「什么都没写」提交成 {@code <p><br></p>}，
    // 那种内容按长度判断是非空，但用户看到的是空白。
    // @param vo 标题（≤50 字）+ 富文本正文
    // @return 成功，或「公告内容不能为空」之类的 400
    @PostMapping("/announcement")
    public RestBean<Void> saveAnnouncement(@RequestBody @Valid AnnouncementSaveVO vo) {
        // sanitize 与纯文本判空都在 Service 里做，Controller 只保证标题非空等字段级约束
        return utils.messageHandle(() -> announcementService.saveAnnouncement(vo));
    }

    /** 删除类/按 id 定位的请求体 */
    // 用 record 而不是普通类：入参不可变，也不需要 setter，Jackson 直接按组件名反序列化。
    // @param id 目标记录主键；@Min(1) 是为了挡住 0——MySQL 里 id=0 不会命中任何行，容易让人误以为「删成功」
    public record IdRequest(@NotNull @Min(1) Integer id) {
    }

    /** 帖子状态类请求体：tid + status（true = 开启该状态） */
    // 置顶、锁定、屏蔽三个接口共用它，所以字段名不能带语义（不能叫 top/locked），
    // 否则同一个 DTO 就没法复用。
    // @param tid    帖子 id
    // @param status true 表示开启（置顶/锁定/屏蔽），false 表示取消
    public record StatusRequest(@NotNull @Min(1) Integer tid,
                                @NotNull Boolean status) {
    }

    /** 改分类请求体：tid 与目标分类 id */
    // 注意字段名是 {@code type} 而不是 {@code typeId}，这是历史命名，前端已按此提交，改名会直接 400。
    // @param tid  帖子 id
    // @param type 目标分类 id（必须已存在）
    public record ChangeTypeRequest(@NotNull @Min(1) Integer tid,
                                    @NotNull @Min(1) Integer type) {
    }
}
