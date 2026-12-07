package com.myproject.service.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.myproject.entity.dto.Account;
import com.myproject.entity.dto.Comment;
import com.myproject.entity.dto.Topic;
import com.myproject.entity.dto.TopicType;
import com.myproject.entity.vo.request.CreateCommentVO;
import com.myproject.entity.vo.response.CommentPageVO;
import com.myproject.entity.vo.response.CommentVO;
import com.myproject.mapper.AccountMapper;
import com.myproject.mapper.CommentMapper;
import com.myproject.mapper.TopicMapper;
import com.myproject.mapper.TopicTypeMapper;
import com.myproject.service.CommentService;
import com.myproject.service.NotificationService;
import com.myproject.utils.Const;
import com.myproject.utils.ContentPreview;
import com.myproject.utils.ContentSanitizer;
import com.myproject.utils.FlowUtils;
import com.myproject.utils.SensitiveWordFilter;
import jakarta.annotation.Resource;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 多级评论服务实现：发表/回复、按顶层分页查询、删除子树。
 * <p>
 * 树不是递归查库，而是把某帖评论按 {@code root_id} 一次性捞出后在内存里组装（{@code buildVO}），
 * 所以 {@code CommentPageVO.total} 是顶层条数（分页用），{@code allTotal} 才是含所有回复的总数
 * （AGENTS.md 坑 22）。
 * <p>
 * 约束：最多 {@link #MAX_DEPTH} 层；同一用户 3 秒内只能发一条；正文先过敏感词词表、再经
 * {@code ContentSanitizer} 白名单过滤，然后判长（纯文本 {@link #MAX_TEXT_LENGTH} 字 /
 * HTML {@link #MAX_HTML_LENGTH} 字符）；
 * jwt-1.0 迁移过来的 Quill Delta 旧评论由 {@code deltaToHtml} 兼容渲染（坑 21）；
 * 删除父评论会连带删整棵子树，不做软删除。
 * <p>
 * 事务与并发：{@code createComment} / {@code deleteComment} 整方法一个事务，落库与通知同生共死，
 * 避免「通知发了但评论没存」。查询方法不开事务——只读且要多表组合，长事务会白占连接。
 * 子回复数靠 {@code root_id} 聚合，不做计数列，因此不存在计数漂移问题，代价是每页多一次 list 查询。
 */
@Service
public class CommentServiceImpl extends ServiceImpl<CommentMapper, Comment> implements CommentService {

    /** 纯文本正文上限：按 sanitize 之后的可见字符计算，标签不占额度 */
    private static final int MAX_TEXT_LENGTH = 2000;
    /** HTML 原文上限：比文本上限高一个量级，给格式标签和图片 URL 留空间 */
    private static final int MAX_HTML_LENGTH = 20000;
    /** 回复树最大层数：第 11 层新建会被拒绝；前端视觉只缩进 3 层（坑 4） */
    private static final int MAX_DEPTH = 10;

    /** 账号 Mapper：查评论者的封禁/禁言状态，以及批量取作者名与头像 */
    @Resource
    AccountMapper accountMapper;

    /** 帖子 Mapper：校验帖子是否存在、是否被屏蔽/锁定、以及取楼主 uid 做通知 */
    @Resource
    TopicMapper topicMapper;

    /** 分类 Mapper：只为读 {@code anonymous} 开关，判断本帖是否需要给楼主匿名 */
    @Resource
    TopicTypeMapper topicTypeMapper;

    /** 频率限制工具：评论走 3 秒/条的业务级限制，独立于全局限流过滤器 */
    @Resource
    FlowUtils flow;

    /** 通知服务：新评论通知楼主、新回复通知被回复者，自己操作自己不通知 */
    @Resource
    NotificationService notificationService;

    /** 正文白名单清洗器：剥脚本/事件属性，评论入库和下发前都要过一遍 */
    @Resource
    ContentSanitizer contentSanitizer;

    /** 正文摘要工具：既用来判空/数字数，也用来生成通知里的 60 字预览 */
    @Resource
    ContentPreview contentPreview;

    /** 敏感词过滤：评论与发帖共用同一份词表，命中就拒绝（内容合规的第一道闸） */
    @Resource
    SensitiveWordFilter sensitiveWordFilter;

    /**
     * 发表评论或回复。
     * <p>顺序：帖子可见性与锁定 → 账号封禁/禁言 → 3 秒频率 → 敏感词 → 正文规整与长度 → 父评论与深度 →
     * 落库并给顶层评论补 root_id → 发通知。
     * <p>用 Map 返回错误而不是抛业务异常，是因为 Controller 只需把 error 键转成 400，
     * 前端 {@code defaultFailure} 直接弹同一条文案，少一层异常映射。
     *
     * @param uid 评论者 id，来自 JWT 过滤器写入的 request 属性
     * @param vo  评论内容与目标帖子，{@code quote} 为空表示顶层评论
     * @return 成功时含 id/rootId；失败时只有 error 键，文案直接展示给用户
     */
    @Override
    @Transactional
    public Map<String, Object> createComment(int uid, CreateCommentVO vo) {
        // 先查帖子：页面停留久了帖子可能已被删，脏 tid 必须在这里挡住
        Topic topic = topicMapper.selectById(vo.getTid());
        // 帖子不存在就直接返回，与下面「被屏蔽」共用同一句文案，避免暴露「帖存在但你看不到」
        if (topic == null) return Map.of("error", "帖子不存在");
        // 被管理员屏蔽的帖子只对作者本人可见，其他人一律当作不存在（坑 16）
        if (topic.getInvisible() != null && topic.getInvisible() == 1 && topic.getUid() != uid) {
            return Map.of("error", "帖子不存在");
        }
        // 锁定帖禁止新增评论，但已有评论仍可读；锁定由管理员在后台设置，作者也不能写
        if (topic.getLocked() != null && topic.getLocked() == 1) {
            return Map.of("error", "帖子已被锁定，无法评论");
        }
        // 封禁/禁言要在这里判：接口鉴权只认角色，不认账号状态（坑 19）
        Account actor = accountMapper.selectById(uid);
        // token 未过期但账号已注销时 actor 可能为 null，判空是为了不抛 NPE
        if (actor != null && actor.isBanned()) {
            return Map.of("error", "您的账号已被封禁，请联系管理员");
        }
        // 禁言只限制写操作，登录与浏览不受影响
        if (actor != null && actor.isMute()) {
            return Map.of("error", "您已被禁言，无法评论");
        }

        // 业务级频率限制的 Redis key，按 uid 分桶，同一个人不同帖子共用配额
        String key = Const.FORUM_TOPIC_COMMENT_COUNTER + uid;
        // 返回 false 表示仍在 3 秒冷却窗口内，直接拒绝且不写库
        if (!flow.limitOnceCheck(key, 3)) {
            return Map.of("error", "评论过于频繁，请稍后再试");
        }

        // 内容合规：评论是公开可见的文本，和发帖同一套词表。放在 length 判断之前 ——
        // 词表匹配的代价与文本长度线性相关，而这里只需要「有没有命中」，不必先算字数。
        // 文案不回显命中词，理由同 TopicPostServiceImpl.createTopic。
        if (sensitiveWordFilter.hit(vo.getContent())) {
            return Map.of("error", "内容含有违规信息，请修改后再评论");
        }

        // 统一成 HTML：新编辑器提交 HTML
        String html = normalizeContent(vo.getContent());
        // 取纯文本用于判空与字数统计（Integer.MAX_VALUE 表示不截断），只含图片时这里会是空串
        String plain = contentPreview.preview(html, Integer.MAX_VALUE);
        // 允许「纯图片评论」：正文空白但含 img 标签也算有内容
        boolean hasImage = !Jsoup.parse(html).select("img").isEmpty();
        // 既无文字又无图片时拒绝，防止 <p></p> 这种空壳入库并刷屏
        if (plain.isBlank() && !hasImage) {
            return Map.of("error", "评论内容不能为空");
        }
        // 长度按可见文字算，避免 <span> 之类的标签占额度
        if (plain.length() > MAX_TEXT_LENGTH) {
            return Map.of("error", "评论最多 " + MAX_TEXT_LENGTH + " 字，当前 " + plain.length() + " 字");
        }
        // 再兜一次 HTML 原文长度，防止构造大量空标签把数据库行撑爆
        if (html.length() > MAX_HTML_LENGTH) {
            return Map.of("error", "评论内容过长（含格式与图片），请删减后重试");
        }

        // parent 是直接父评论（null 表示顶层评论），rootId 是所在树的顶层评论 id
        Comment parent = null;
        // 顶层评论此刻还不知道自己的 id，先留 null，落库后再回填
        Integer rootId = null;
        // quote 非空说明这是一条回复，需要解析父链
        if (vo.getQuote() != null) {
            // 父评论必须真实存在，否则会写入一条找不到父级的孤儿回复
            parent = this.getById(vo.getQuote());
            // 父评论已被删除（或前端传了乱值）时直接拒绝
            if (parent == null) return Map.of("error", "引用的评论不存在");
            // 防止把 A 帖的评论挂到 B 帖下，否则 root_id 建出来的树会跨帖
            if (!Objects.equals(parent.getTid(), vo.getTid())) {
                return Map.of("error", "评论与帖子不匹配");
            }
            // 新评论至少比父评论深一层，所以从 1 起算
            int depth = 1;
            // 游标沿 quote 链向上追溯
            Comment cursor = parent;
            // 每上溯一层深度 +1，到 MAX_DEPTH 就停，脏数据成环时也不会死循环
            while (cursor.getQuote() != null && depth < MAX_DEPTH) {
                // 层数先加，再取上一层，保证 depth 与 cursor 指向的层数一致
                depth++;
                // 取上一层评论，取不到说明链断了
                cursor = this.getById(cursor.getQuote());
                // 父被删导致链断裂时按当前深度计算，不再继续上溯
                if (cursor == null) break;
            }
            // 达到上限就拒绝，保证树最多 MAX_DEPTH 层（坑 4）
            if (depth >= MAX_DEPTH) {
                return Map.of("error", "回复层级最多 " + MAX_DEPTH + " 层");
            }
            // 父评论已回填过 root_id 就直接继承；老数据为空时才回查一次整条链
            rootId = parent.getRootId() != null ? parent.getRootId() : resolveRootId(parent);
        }

        // 构造实体；rootId 传 null 是因为顶层评论要落库拿到自增 id 后才能把 root_id 指回自己
        Comment comment = new Comment(null, uid, vo.getTid(), html, new Date(), vo.getQuote(), rootId);
        // save 返回 false 说明插入行数为 0，基本只有数据库异常，交给统一文案
        if (!this.save(comment)) {
            return Map.of("error", "评论失败，请联系管理员");
        }
        // 顶层评论插入后才知道自己的 id，补一次 root_id
        if (rootId == null) {
            // 用 update 直接改 root_id = id，避免再 select 整行回来赋值
            this.update(new LambdaUpdateWrapper<Comment>()
                    // 按刚生成的主键定位，只会命中这一行
                    .eq(Comment::getId, comment.getId())
                    // 顶层评论的 root_id 约定等于自身 id，后续「按 root_id 捞整棵树」才成立
                    .set(Comment::getRootId, comment.getId()));
            // 同步内存对象，返回值里的 rootId 才不是 null
            comment.setRootId(comment.getId());
        }

        // 通知正文用 60 字摘要，太长会把消息列表撑开，也可能带上格式化标签
        String preview = contentPreview.preview(html, 60);
        // 纯图片评论没有文字，用占位符代替，否则消息里是一片空白
        if (preview.isBlank()) preview = "[图片]";
        // 通知点击后跳详情页，必须与前端路由 /index/topic/:id 保持一致
        String url = "/index/topic/" + vo.getTid();
        // 顶层评论通知楼主；回复只通知被回复的人
        if (parent == null) {
            // 自己评论自己的帖子不通知，省掉无意义的自弹消息
            if (topic.getUid() != null && !topic.getUid().equals(uid)) {
                notificationService.create(topic.getUid(), "帖子收到新评论", preview, "comment", url);
            }
        } else if (parent.getUid() != null && !parent.getUid().equals(uid)) {
            // 多级回复只通知直接父评论作者，避免每层都去打扰楼主
            notificationService.create(parent.getUid(), "评论收到新回复", preview, "reply", url);
        }

        // 只回传前端紧接着要用的两个字段：新评论 id 用于滚动定位，rootId 用于把回复挂到正确的树上
        return Map.of("id", comment.getId(), "rootId", comment.getRootId());
    }

    /**
     * 按顶层评论分页查询，一次返回本页所有顶层评论及其完整回复树。
     * <p>顶层分页用 SQL，子级不分页：校园论坛单帖评论量小，一次捞完再在内存里组装更简单，
     * 也不会出现「回复翻页」的割裂感。被屏蔽的帖子对非作者返回空列表而不是报错（坑 16）。
     *
     * @param tid          帖子 id
     * @param page         页码，从 1 开始
     * @param size         每页顶层评论条数
     * @param requesterUid 当前登录用户 id，用于判断可见性与匿名
     * @return 分页结果；total 是顶层数（分页用），allTotal 是含所有回复的总数（坑 22）
     */
    @Override
    public CommentPageVO<CommentVO> listComments(int tid, int page, int size, int requesterUid) {
        // 匿名帖：楼主自己的评论也要对别人匿名，否则一点开评论就暴露了
        Topic topic = topicMapper.selectById(tid);
        // 帖子不存在（已被删除）时返回空页，前端不必为 404 单独写分支
        if (topic == null) {
            return CommentPageVO.of(List.of(), 0, 0, page, size, 0);
        }
        // 屏蔽帖对非作者等同于不存在，同样给空页而不是 400，避免靠状态码探测帖子是否存在
        if (topic.getInvisible() != null && topic.getInvisible() == 1 && topic.getUid() != requesterUid) {
            return CommentPageVO.of(List.of(), 0, 0, page, size, 0);
        }
        // 提前取成 final 局部变量，下面的 lambda 要用，避免捕获整个可变对象
        final Integer topicUid = topic.getUid();
        // 分类的 anonymous 开关决定「楼主评论是否对他人匿名」，整页只查一次，所有层级复用
        final boolean anonymousTopic = this.isAnonymousTopic(topic);

        // 顶层评论才参与分页：quote 为 null 即顶层，按发表时间正序排（楼层顺序）
        Page<Comment> result = this.page(new Page<>(page, size), new LambdaQueryWrapper<Comment>()
                .eq(Comment::getTid, tid)
                .isNull(Comment::getQuote)
                .orderByAsc(Comment::getTime));
        // 含所有回复的总数单独统计一次，给前端标题「评论 (x)」用，不受本页影响
        long allTotal = this.count(new LambdaQueryWrapper<Comment>().eq(Comment::getTid, tid));

        // 本页的顶层评论
        List<Comment> roots = result.getRecords();
        // 本页没有顶层评论时提前返回，省掉后面的 ids 查询与批量查账号
        if (roots.isEmpty()) {
            return CommentPageVO.of(List.of(), result.getTotal(), allTotal,
                    result.getCurrent(), result.getSize(), result.getPages());
        }

        // 顶层评论分页，但一次把本页所有顶层评论的后代取出来，再在内存里建树。
        // 校园论坛单帖评论量有限，这样比子级分页简单，也不会出现“回复翻页”的割裂感。
        // 只要本页的顶层 id 集合，下面用它拼 in 条件
        List<Integer> rootIds = roots.stream().map(Comment::getId).toList();
        // root_id 命中说明是这些顶层评论的后代；id 命中说明是顶层评论自己（老数据 root_id 可能还没回填）
        List<Comment> all = this.list(new LambdaQueryWrapper<Comment>()
                .eq(Comment::getTid, tid)
                .and(w -> w.in(Comment::getRootId, rootIds).or().in(Comment::getId, rootIds))
                .orderByAsc(Comment::getTime));

        // id → 评论，供 buildVO 查父评论的作者名；重复 id 只留先出现的一条，防御脏重复数据
        Map<Integer, Comment> byId = all.stream()
                .collect(Collectors.toMap(Comment::getId, c -> c, (a, b) -> a));
        // 父 id → 子评论列表，作为递归下钻的邻接表；顶层评论 quote 为 null 会被过滤掉
        Map<Integer, List<Comment>> children = all.stream()
                .filter(c -> c.getQuote() != null)
                .collect(Collectors.groupingBy(Comment::getQuote));

        // 收集本页涉及的作者 uid，一次性批量查账号，避免每条评论都单独查一次库
        Set<Integer> uids = all.stream().map(Comment::getUid).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        // uid → 账号，只在本请求内有效的用户缓存
        Map<Integer, Account> userCache = new HashMap<>();
        // uids 为空时 selectBatchIds 会拼出 in () 造成语法错误，必须先判空
        if (!uids.isEmpty()) {
            // 批量查回来后放进缓存，键是账号主键
            accountMapper.selectBatchIds(uids).forEach(a -> userCache.put(a.getId(), a));
        }

        // 只把本页的顶层评论转成 VO，回复由 buildVO 递归挂到 replies 上
        List<CommentVO> items = roots.stream()
                .map(c -> buildVO(c, byId, children, userCache, anonymousTopic, topicUid, requesterUid))
                .toList();
        // total/pages 用 SQL 分页的原始值（顶层条数），allTotal 才是含回复的总数
        return CommentPageVO.of(items, result.getTotal(), allTotal,
                result.getCurrent(), result.getSize(), result.getPages());
    }

    /**
     * 把一条评论转成 VO，并递归挂上它的所有子回复。
     * <p>递归深度由写入时的 MAX_DEPTH 校验保证，这里不再重复判层；但依赖 children 里没有环，
     * 环只可能来自手工改库，正常业务流程不会产生。
     *
     * @param c              当前评论
     * @param byId           本次请求内 id → 评论 的索引
     * @param children       本次请求内 父 id → 子评论列表 的索引
     * @param userCache      本次请求内 uid → 账号 的缓存
     * @param anonymousTopic 帖子所在分类是否开启匿名
     * @param topicUid       楼主 uid，用于匿名判定
     * @param requesterUid   请求者 uid，本人看自己的评论不做匿名
     * @return 带 replies 的评论 VO，无子回复时 replies 为空列表
     */
    private CommentVO buildVO(Comment c, Map<Integer, Comment> byId, Map<Integer, List<Comment>> children,
                              Map<Integer, Account> userCache, boolean anonymousTopic,
                              Integer topicUid, int requesterUid) {
        // 先转基础字段，匿名的三个脱敏字段在 convert 里处理
        CommentVO vo = convert(c, userCache, anonymousTopic, topicUid, requesterUid);
        // 有 quote 说明是回复，需要补「回复 @谁」
        if (c.getQuote() != null) {
            // 父评论可能已被删除而不在结果集里，取不到就留空
            Comment parent = byId.get(c.getQuote());
            // 父评论存在才补显示名
            if (parent != null) {
                // 父评论作者名同样要走匿名逻辑，否则匿名帖会通过「回复 @真名」泄露楼主
                vo.setReplyToUsername(displayName(parent, userCache, anonymousTopic, topicUid, requesterUid));
            }
        }
        // 递归组装子回复；没有子节点时给空列表，前端 v-for 不用判 null
        vo.setReplies(children.getOrDefault(c.getId(), List.of()).stream()
                .map(child -> buildVO(child, byId, children, userCache, anonymousTopic, topicUid, requesterUid))
                .collect(Collectors.toList()));
        // 递归出口：没有子节点时上面 stream 产出空列表，自然结束
        return vo;
    }

    /**
     * 评论 → VO 的字段填充与匿名脱敏。
     * <p>匿名只在「分类匿名 + 评论者是楼主 + 查看者不是本人」三个条件同时成立时生效；
     * 其他人的评论仍显示真名，否则整帖变成一片匿名，讨论就失去指向了。
     *
     * @param c              待转换的评论
     * @param userCache      本次请求内 uid → 账号 的缓存
     * @param anonymousTopic 帖子所在分类是否开启匿名
     * @param topicUid       楼主 uid
     * @param requesterUid   请求者 uid
     * @return 转换后的 VO，未匿名时已补齐作者名与头像
     */
    private CommentVO convert(Comment c, Map<Integer, Account> userCache, boolean anonymousTopic,
                              Integer topicUid, int requesterUid) {
        // 反射按同名字段拷贝，id/tid/uid/time 等直接对上，两边缺字段会静默跳过
        CommentVO vo = c.asViewObject(CommentVO.class);
        // 历史评论可能是 Delta JSON / 纯文本，统一转成安全 HTML 再下发
        vo.setContent(normalizeContent(c.getContent()));
        // root_id 透传给前端，删除或折叠整棵树时要用
        vo.setRootId(c.getRootId());

        // 匿名帖楼主发的评论：除楼主自己外，其他人看到「匿名同学」
        if (anonymousTopic && topicUid != null && topicUid.equals(c.getUid()) && requesterUid != c.getUid()) {
            // uid 置 null 从根上断掉前端「点头像进主页」的可能（坑 13）
            vo.setUid(null);
            // 统一称呼，不要做用户名脱敏，否则不同长度的星号能反推出字数
            vo.setUsername("匿名同学");
            // 头像一并抹掉，否则头像还是同一张图，等于没匿名
            vo.setAvatar(null);
            // 脱敏完成直接返回，不再走下面的补全逻辑
            return vo;
        }
        // 正常路径：从批量缓存里取作者账号
        Account account = userCache.get(c.getUid());
        // 查得到才补展示字段
        if (account != null) {
            // 补用户名，避免前端每条评论再查一次用户信息
            vo.setUsername(account.getUsername());
            // 头像可能为 null（没上传过），前端有默认图兜底
            vo.setAvatar(account.getAvatar());
        } else {
            // 账号被删或 uid 为空：给占位名，别让页面出现 null
            vo.setUsername("未知用户");
        }
        // 返回补全后的 VO
        return vo;
    }

    /**
     * 只取「用于 @ 的显示名」，供「回复 @xxx」文案使用。
     * <p>与 convert 共用同一套匿名规则，否则可以通过 @ 文案绕过匿名看到楼主真名。
     *
     * @param c              父评论（被回复的那条）
     * @param userCache      本次请求内 uid → 账号 的缓存
     * @param anonymousTopic 帖子所在分类是否开启匿名
     * @param topicUid       楼主 uid
     * @param requesterUid   请求者 uid
     * @return 显示名；匿名帖楼主对他人返回「匿名同学」，取不到账号时返回「未知用户」
     */
    private String displayName(Comment c, Map<Integer, Account> userCache, boolean anonymousTopic,
                               Integer topicUid, int requesterUid) {
        // 匿名帖楼主 + 非本人查看：绝不能返回真名
        if (anonymousTopic && topicUid != null && topicUid.equals(c.getUid()) && requesterUid != c.getUid()) {
            return "匿名同学";
        }
        // 其余情况直接取用户名
        Account account = userCache.get(c.getUid());
        // 三元兜底，避免返回 null 让前端拼出「回复 @null」
        return account != null ? account.getUsername() : "未知用户";
    }

    /**
     * 判断帖子所在分类是否开启匿名。
     * <p>匿名开关在 db_topic_type.anonymous 上，而不是把 uid 置空（坑 13）；
     * 每次列表请求查一次库，不做缓存，因为管理员可能随时改分类配置。
     *
     * @param topic 帖子，可能为 null
     * @return true 表示该分类下的帖子需要对他人隐藏楼主身份
     */
    private boolean isAnonymousTopic(Topic topic) {
        // 帖子为空时按不匿名处理，宁可显示也不能抛 NPE
        if (topic == null) {
            return false;
        }
        // 分类 id 可能指向已删除的分类，selectById 会返回 null
        TopicType type = topicTypeMapper.selectById(topic.getType());
        // anonymous 是 Boolean 包装类型，用 Boolean.TRUE.equals 避免拆箱 NPE
        return type != null && Boolean.TRUE.equals(type.getAnonymous());
    }

    /**
     * 兜底回查一条评论所属的顶层评论 id，用于 root_id 还没回填过的老数据。
     * <p>沿 quote 链上溯到最顶层；guard 是防环保护（脏数据里可能出现 A→B→A 的引用环）。
     *
     * @param c 起始评论
     * @return 顶层评论 id：优先用它自己的 root_id，没回填过就用它自己的 id
     */
    private Integer resolveRootId(Comment c) {
        // 游标从当前评论开始
        Comment cursor = c;
        // 上溯次数上限，比 MAX_DEPTH 多留 5 次余量，兼容历史超深数据
        int guard = 0;
        // 只要有父评论且未超次数就继续往上走
        while (cursor.getQuote() != null && guard++ < MAX_DEPTH + 5) {
            // 查父评论，被删了就拿不到
            Comment parent = this.getById(cursor.getQuote());
            // 父评论不存在说明链断了，当前节点就是能找到的最顶层
            if (parent == null) break;
            // 继续上移一层
            cursor = parent;
        }
        // 顶层评论的 root_id 约定等于自身 id，老数据可能为空，这里再兜一次
        return cursor.getRootId() != null ? cursor.getRootId() : cursor.getId();
    }

    /**
     * 把三种历史格式统一成 HTML：
     * 1. 新编辑器提交的 HTML；
     * 2. 早期 Quill Delta JSON（jwt-1.0 迁移过来的数据）；
     * 3. 纯文本（含换行）。
     * <p>三条分支的产出都必须是「能直接下发的安全 HTML」：HTML/Delta 分支交给白名单清洗器，
     * 纯文本分支自己转义。顺序很重要——先判断 Delta，再判断 HTML，最后才当纯文本，
     * 反过来会把 Delta 里的花括号与引号当文本原样输出。
     *
     * @param raw 数据库里存的原样内容，可能为 null
     * @return 清洗后的 HTML 片段，空内容返回空串
     */
    private String normalizeContent(String raw) {
        // null 或全空白直接归一成空串，后续判空与长度统计都基于它
        if (raw == null || raw.isBlank()) {
            return "";
        }
        // 只看行首：老数据可能带前导空格或换行，用 stripLeading 而不是 trim，保留内容本身的尾随空白语义
        String trimmed = raw.stripLeading();
        // Delta JSON 的特征开头就是引号 ops 引号冒号，比真解析一次 JSON 更便宜，也不会因脏数据抛异常
        if (trimmed.startsWith("{\"ops\":")) {
            // Delta 转出的 HTML 仍要过白名单，因为里面的 link/image 值是外部可控的
            return contentSanitizer.sanitize(deltaToHtml(raw));
        }
        // 含「字母开头的标签」就视为 HTML，交给白名单清洗，剥掉 script 与事件属性
        if (trimmed.matches("(?s).*<[a-zA-Z][^>]*>.*")) {
            return contentSanitizer.sanitize(raw);
        }
        // 纯文本：先转义 & < >，否则用户输入的 script 标签会被浏览器当代码执行（XSS）
        String escaped = HtmlUtils.htmlEscape(raw)
                // CRLF 统一成 LF，避免 Windows 换行多出一层空行
                .replace("\r\n", "\n")
                // 换行转 br，富文本容器里裸换行符不会生效
                .replace("\n", "<br>");
        // 外面套 p，与编辑器产出的结构一致，前端样式才能统一控制段间距
        return "<p>" + escaped + "</p>";
    }

    /**
     * 旧评论是 Delta JSON。这里只还原文本、粗体/斜体/下划线/删除线/代码/链接/图片，
     * 其他块级格式（列表、标题）按文本处理，保证旧数据能读且不丢内容。
     * <p>格式只做嵌套包裹、不做叠加判断，所以粗体+斜体的顺序与外层标签和 Quill 一致，
     * 视觉结果相同即可；链接与图片只放行 http/https，挡掉 javascript: 与 data: 伪协议。
     *
     * @param deltaJson Quill Delta 的 JSON 字符串
     * @return 安全 HTML 片段；解析失败时返回空串，绝不让整页评论因脏数据 500
     */
    private String deltaToHtml(String deltaJson) {
        // 解析失败不能让整个评论列表报错，所以整段包在 try 里
        try {
            // 老数据是 Quill Delta 对象，顶层只有一个 ops 数组
            JSONObject root = JSON.parseObject(deltaJson);
            // parseObject 对 "null" 字面量会返回 null，这里先判空再取数组
            JSONArray ops = root == null ? null : root.getJSONArray("ops");
            // 没有 ops 就是无效 Delta，按空内容处理
            if (ops == null) return "";
            // 逐 op 拼 HTML，用 StringBuilder 避免反复创建字符串
            StringBuilder html = new StringBuilder();
            for (int i = 0; i < ops.size(); i++) {
                // 单个 op 形如 {insert, attributes}
                JSONObject op = ops.getJSONObject(i);
                // 数组里混进 null 元素时跳过，不中断后面内容的渲染
                if (op == null) continue;
                // insert 可能是 String（文本）或 JSONObject（图片等 embed）
                Object insert = op.get("insert");
                // 文本分支：Java 17 的模式匹配 instanceof，省掉显式强转
                if (insert instanceof String text) {
                    // 先转义再按换行切 br，顺序反了会把刚生成的 br 也转义掉
                    String value = HtmlUtils.htmlEscape(text)
                            .replace("\r\n", "\n")
                            .replace("\n", "<br>");
                    // attributes 可能不存在（纯文本 op），getJSONObject 返回 null
                    JSONObject attrs = op.getJSONObject("attributes");
                    // 只有带格式的 op 才需要包标签
                    if (attrs != null) {
                        // 用 Boolean.TRUE.equals 而不是直接比较，getBoolean 返回 null 时不会拆箱 NPE
                        if (Boolean.TRUE.equals(attrs.getBoolean("bold"))) value = "<strong>" + value + "</strong>";
                        // 斜体
                        if (Boolean.TRUE.equals(attrs.getBoolean("italic"))) value = "<em>" + value + "</em>";
                        // 下划线
                        if (Boolean.TRUE.equals(attrs.getBoolean("underline"))) value = "<u>" + value + "</u>";
                        // 删除线
                        if (Boolean.TRUE.equals(attrs.getBoolean("strike"))) value = "<s>" + value + "</s>";
                        // 行内代码
                        if (Boolean.TRUE.equals(attrs.getBoolean("code"))) value = "<code>" + value + "</code>";
                        // 链接单独处理：只放行 http 与 https，挡掉 javascript 伪协议
                        String link = attrs.getString("link");
                        // 协议前缀不合法就整段丢弃链接，只保留文本
                        if (link != null && (link.startsWith("http://") || link.startsWith("https://"))) {
                            // href 再做一次转义，防止 URL 里塞引号逃逸出属性
                            value = "<a href=\"" + HtmlUtils.htmlEscape(link) + "\" target=\"_blank\" rel=\"noopener\">"
                                    // 链接文本（已转义并套好格式标签）
                                    + value + "</a>";
                        }
                    }
                    // 追加这一段的 HTML
                    html.append(value);
                } else if (insert instanceof JSONObject embed) {
                    // 图片 embed 形如 {image: https 地址}
                    String image = embed.getString("image");
                    // 同样只允许 http 与 https，挡掉 data URI 与 file 协议
                    if (image != null && (image.startsWith("http://") || image.startsWith("https://"))) {
                        // src 转义后拼成 img，不附带任何事件属性
                        html.append("<img src=\"").append(HtmlUtils.htmlEscape(image)).append("\">");
                    }
                }
            }
            // 整段包一层 p，与 normalizeContent 纯文本分支的产出结构保持一致
            return "<p>" + html + "</p>";
        } catch (Exception e) {
            // 脏 Delta 不让整个评论列表报错，降级为空
            return "";
        }
    }

    /**
     * 删除评论，连带删除整棵回复子树。
     * <p>权限：评论作者本人，或该帖楼主。不做软删除——父评论留在库里而子回复全没了，
     * 前端会出现「回复 @一个不存在的评论」，所以这里用 BFS 把 quote 链上的后代一次性收集后批量删。
     * <p>为什么用 BFS 而不用递归 SQL：一次 list 出本帖全部评论在内存里建邻接表，
     * 只需 1 次查询就能删掉任意深度，深度不受 MAX_DEPTH 限制。
     *
     * @param uid 操作者 id
     * @param id  待删评论 id
     * @return null 表示成功；非 null 是给前端直接展示的失败原因
     */
    @Override
    @Transactional
    public String deleteComment(int uid, int id) {
        // 先取目标评论，拿它的 tid 和 uid 做权限判定
        Comment comment = this.getById(id);
        // 评论可能已被别人删掉（前端重复点击或链接过期），直接告知
        if (comment == null) return "评论不存在";

        // 作者本人当然可以删
        boolean isOwner = Objects.equals(comment.getUid(), uid);
        // 楼主也可以删自己帖子下的任意评论，属于管理需要
        boolean isTopicAuthor = false;
        // 不是作者时才多查一次帖子，省掉一次无用查询
        if (!isOwner) {
            // 取评论所属帖子，判断当前用户是否楼主
            Topic topic = topicMapper.selectById(comment.getTid());
            // 帖子可能已被删除，此时 topic 为 null，按无权限处理即可
            isTopicAuthor = topic != null && Objects.equals(topic.getUid(), uid);
        }
        // 两个条件都不满足就拒绝，避免越权删他人评论
        if (!isOwner && !isTopicAuthor) return "无权删除此评论";

        // 删除整棵子树：父评论被删后，子回复不能变成孤儿
        // 一次取出本帖全部评论，避免逐层递归查库（单帖评论量有限）
        List<Comment> all = this.list(new LambdaQueryWrapper<Comment>().eq(Comment::getTid, comment.getTid()));
        // 父 id → 子 id 列表，就是 BFS 用的邻接表
        Map<Integer, List<Integer>> children = all.stream()
                // 顶层评论没有父，不参与分组
                .filter(c -> c.getQuote() != null)
                // 按 quote 分组，值只保留 id，这里不需要整行数据
                .collect(Collectors.groupingBy(Comment::getQuote,
                        Collectors.mapping(Comment::getId, Collectors.toList())));
        // 待删 id 集合，用 Set 天然去重，也顺便当「已访问」标记
        Set<Integer> ids = new HashSet<>();
        // BFS 队列，从目标评论自己开始
        Deque<Integer> queue = new ArrayDeque<>();
        // 先把目标评论入队
        queue.add(id);
        // 队列空了说明整棵子树都遍历完
        while (!queue.isEmpty()) {
            // 取出一个待处理节点
            int current = queue.poll();
            // add 返回 false 说明访问过（脏数据成环时会出现），跳过避免死循环
            if (!ids.add(current)) continue;
            // 把它的直接子回复排进队列；没有子节点时 getOrDefault 给空列表
            queue.addAll(children.getOrDefault(current, List.of()));
        }
        // 批量删除；返回 false 说明一行都没删掉，交给统一错误文案
        return this.removeByIds(ids) ? null : "删除失败，请联系管理员";
    }
}
