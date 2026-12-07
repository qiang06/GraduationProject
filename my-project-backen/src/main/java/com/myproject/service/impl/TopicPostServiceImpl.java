package com.myproject.service.impl;

// 导入区按来源分成三组：第三方框架 / 项目内领域对象 / JDK 工具。
// 本类是论坛帖子的唯一写入入口，既要读账号与隐私、又要管互动表与缓存，所以依赖比别人多。
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.TypeReference;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
// 实体（dto 包）：账号、资料、隐私开关、帖子、点赞/收藏互动、分类。
// 都用实体而不是自建 DO，是为了让 MyBatis-Plus 的 Lambda 条件能直接引用字段方法。
import com.myproject.entity.dto.Account;
import com.myproject.entity.dto.AccountDetails;
import com.myproject.entity.dto.AccountPrivacy;
import com.myproject.entity.dto.Topic;
// 下面三个是互动与分类表：点赞、收藏按 (tid, uid) 唯一，分类表决定匿名与 extra 白名单。
import com.myproject.entity.dto.TopicInteractCollect;
import com.myproject.entity.dto.TopicInteractLike;
import com.myproject.entity.dto.TopicType;
// 入参 VO：发帖、改帖、分类新建与修改；注解校验在 Controller 完成，这里只跑业务规则。
import com.myproject.entity.vo.request.CreateTopicVO;
import com.myproject.entity.vo.request.TopicTypeCreateVO;
import com.myproject.entity.vo.request.TopicTypeUpdateVO;
import com.myproject.entity.vo.request.UpdateTopicVO;
// 出参 VO：分页包装、作者信息、帖子详情、列表卡片、置顶条目。
import com.myproject.entity.vo.response.PageVO;
import com.myproject.entity.vo.response.TopicAuthorVO;
import com.myproject.entity.vo.response.TopicDetailVO;
import com.myproject.entity.vo.response.TopicPreviewVO;
import com.myproject.entity.vo.response.TopicTopVO;
// Mapper 共 6 个：账号一个，论坛表五个（帖子、评论、点赞、收藏、分类）。
// 全部走 MyBatis-Plus 的条件构造器，本类没有手写 SQL。
import com.myproject.mapper.AccountMapper;
import com.myproject.mapper.CommentMapper;
import com.myproject.mapper.TopicInteractCollectMapper;
import com.myproject.mapper.TopicInteractLikeMapper;
import com.myproject.mapper.TopicMapper;
import com.myproject.mapper.TopicTypeMapper;
// 需要跨领域读账号资料与隐私开关，所以额外注入这两个 Service。
// 依赖方向是单向的：本类读账号域，账号域不反过来读帖子域。
import com.myproject.service.AccountDetailsService;
import com.myproject.service.AccountPrivacyService;
import com.myproject.service.TopicPostService;
// 工具类：常量定义、正文摘要与白名单清洗、敏感词过滤、限流计数、Redis 缓存读写。
import com.myproject.utils.Const;
import com.myproject.utils.ContentPreview;
import com.myproject.utils.ContentSanitizer;
import com.myproject.utils.FlowUtils;
import com.myproject.utils.RedisCacheUtils;
import com.myproject.utils.SensitiveWordFilter;
// 框架与第三方：@Resource 注入、jsoup 的无标签清洗、Redis 字符串模板、@Service 与声明式事务。
import jakarta.annotation.Resource;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// JDK 基础容器：Date 承载发帖与收藏时间，List/Map/Set 装批量查询的中间结果。
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
// 并发与 Stream：TimeUnit 只在缓存 TTL 上做单位换算，Collectors 把批量查询结果归约成 Map。
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 帖子服务实现：发帖、列表/详情、编辑删除、收藏、置顶与管理端维护。
 * <p>
 * 几个容易踩的点：
 * <ul>
 *   <li>匿名由 {@code db_topic_type.anonymous} 决定，不是清 uid —— 列表里对非作者把 uid 置空，
 *       详情/评论只隐藏作者身份，作者本人仍可编辑/删除（AGENTS.md 坑 13）；</li>
 *   <li>{@code extra} 只接受 {@link #EXTRA_KEYS} 里按分类 code 列出的键，值经 jsoup 去标签并截断，
 *       前端 {@code TopicEditor.vue} 的 {@code extraFields} 要同步改（坑 12）；</li>
 *   <li>列表预览走 {@code topic:preview:} Redis 缓存（{@link #PREVIEW_CACHE_MINUTES} 分钟），
 *       任何写操作（编辑/删帖/改状态/置顶/屏蔽）都必须清掉，否则列表显示旧内容（坑 14）；</li>
 *   <li>{@code locked=1} 禁止评论与编辑（作者也不行），{@code invisible=1} 对非作者等同于「不存在」（坑 16）。</li>
 * </ul>
 * 返回 {@code String} 的方法沿用「null 表示成功，否则是给前端的错误文案」的约定。
 * <p>
 * 事务只加在「要连删子表」的两个方法上（用户删帖、管理端删帖）：其余写操作都是单表单行更新，
 * 一条 SQL 本身就是原子的，硬加 {@code @Transactional} 只会多一次提交与连接占用。
 * <p>
 * 已知局限：{@link #evictPreviewCache()} 在事务提交之前执行，极端并发下别的请求可能把旧列表再写回缓存，
 * 只能靠 {@link #PREVIEW_CACHE_MINUTES} 分钟的自过期兜底；对本项目的数据量而言这个窗口可以接受。
 * <p>
 * 解析顺序上还有一条隐含约定：所有写操作都先查 {@code db_account} 判封禁/禁言，再判作者身份，
 * 这样被封禁的用户连「这条帖子是不是我的」都探测不到，避免把权限判断当信息泄露通道。
 */
@Service
public class TopicPostServiceImpl extends ServiceImpl<TopicMapper, Topic> implements TopicPostService {

    /**
     * 帖子列表缓存时长（分钟）。
     * 取值偏短是因为列表项里含点赞/收藏数，这两个数变化频繁，
     * 缓存太久会出现「刚点赞但列表数字没变」的困惑。
     */
    private static final long PREVIEW_CACHE_MINUTES = 2;

    /**
     * 各分类允许的额外字段白名单。
     * 表白墙不需要结构化字段，匿名由 db_topic_type.anonymous 控制。
     */
    private static final Map<String, Set<String>> EXTRA_KEYS = Map.of(
            "lost", Set.of("item", "place", "happenedAt", "contact", "status"),
            "activity", Set.of("startAt", "endAt", "place", "organizer")
    );

    /** 账号表 Mapper：写操作前查封禁/禁言，列表里批量补作者名与头像 */
    @Resource
    AccountMapper accountMapper;

    /** 资料服务：详情页作者面板要补性别/手机/QQ/微信/简介 */
    @Resource
    AccountDetailsService accountDetailsService;

    /** 隐私服务：取到作者「需要隐藏的字段名」，逐个决定是否下发 */
    @Resource
    AccountPrivacyService accountPrivacyService;

    /** 分类表 Mapper：code 与 anonymous 都在这里，匿名判定完全依赖它 */
    @Resource
    TopicTypeMapper topicTypeMapper;

    /** 评论表 Mapper：删帖时级联清理评论，本项目不做软删除 */
    @Resource
    CommentMapper commentMapper;

    /** 正文消毒器：发帖与编辑入库前统一过 jsoup 白名单，正文在前端是 v-html 渲染的 */
    @Resource
    ContentSanitizer contentSanitizer;

    /** 摘要/封面提取器：列表页只下发一行纯文本摘要和一张封面图，不整段下发正文 */
    @Resource
    ContentPreview contentPreview;

    /** Redis 缓存封装：列表分页结果按 key 存取，写操作后按前缀整体清除 */
    @Resource
    RedisCacheUtils cacheUtils;

    /** 点赞表 Mapper：详情取单帖计数、列表按 tid 分组批量统计、删帖时一起清 */
    @Resource
    TopicInteractLikeMapper likeMapper;
    /** 收藏表 Mapper：详情计数、列表批量统计、删帖时一起清 */
    @Resource
    TopicInteractCollectMapper collectMapper;

    /** 业务级限流：发帖 10 秒一次，与 FlowLimitingFilter 的全局限流互补 */
    @Resource
    FlowUtils flow;

    /** 敏感词过滤：发帖/编辑入库前过一遍词表，命中就拒绝（内容合规的第一道闸） */
    @Resource
    SensitiveWordFilter sensitiveWordFilter;

    /** 原生 Redis 模板：本类实际没有直接用到（缓存全走 cacheUtils），保留原声明不做无谓结构变更 */
    @Resource
    StringRedisTemplate stringRedisTemplate;

    /**
     * 发布新帖。
     * <p>顺序固定为：分类校验 → 封禁/禁言 → 频率限制 → 敏感词 → 正文白名单过滤 → 落库 → 清列表缓存。
     * 校验全部放在过滤之前，是因为 jsoup 解析是整段文本，给注定失败的请求做消毒纯属浪费。
     *
     * @param uid 发帖人 id，由 Controller 从 JWT 解析后的 request attribute 传入
     * @param vo  标题、正文 HTML、分类 id、分类扩展字段
     * @return null 表示成功；否则是可直接展示给用户的错误文案
     */
    @Override
    public String createTopic(int uid, CreateTopicVO vo) {
        // 先确认分类存在：type 是前端下拉框给的值，可能已被管理员删除，也可能是伪造的 id
        TopicType type = topicTypeMapper.selectById(vo.getType());
        // 分类不存在就没法决定匿名性与扩展字段白名单，直接挡在入库之前
        if (type == null) {
            return "帖子分类不存在";
        }
        // 封禁/禁言必须以库为准：token 里的 authorities 只代表登录那一刻的状态
        Account actor = accountMapper.selectById(uid);
        if (actor != null && actor.isBanned()) {
            return "您的账号已被封禁，请联系管理员";  // 封禁是账号级，连浏览都该被 JwtAuthorizeFilter 拦掉
        }
        // 禁言只拦写操作，用户仍能正常浏览，所以提示语要说明「无法发布」而不是「禁止访问」
        if (actor != null && actor.isMute()) {
            return "您已被禁言，无法发布帖子";  // 查不到账号时不拦，交给后续的 save 暴露数据问题
        }
        // 业务级频率限制：同一账号 10 秒内只能发一帖，挡的是手抖连点而不是脚本刷帖
        String key = Const.FORUM_TOPIC_CREATE_COUNTER + uid;
        // limitOnceCheck 是 Redis SETNX + 过期时间，10 表示 10 秒内这个 key 只能用一次
        if (!flow.limitOnceCheck(key, 10)) {
            return "发帖过于频繁，请稍后再试";  // 前端 toast 直接展示这句，不要带技术细节
        }
        // 内容合规：标题和正文都要过词表（标题同样会出现在列表页，只查正文等于留后门）。
        // 文案故意笼统，不回显命中的是哪个词 —— 回显等于告诉对方改一个字就能绕过；
        // 命中词只进后端日志，方便管理员核查而无须翻正文。
        if (sensitiveWordFilter.hit(vo.getTitle()) || sensitiveWordFilter.hit(vo.getContent())) {
            return "内容含有违规信息，请修改后再发布";
        }
        // 入库前过滤：正文在前端以 v-html 渲染，不过滤等于开放存储型 XSS
        Topic topic = new Topic(null, vo.getTitle(),
                // 先 sanitize 再入库，保证库里永远只有白名单内的标签，读取时不必再过滤
                contentSanitizer.sanitize(vo.getContent()),
                uid, vo.getType(), new Date(), 0, 0, 0,
                // 末尾三个 0 依次是 top / locked / invisible：新帖一律不置顶、不锁定、不屏蔽
                this.normalizeExtra(type, vo.getExtra(), null));
        // save 返回 false 通常意味着主键冲突或连接问题，此时不能清缓存装作成功
        if (!this.save(topic)) {
            return "发帖失败，请联系管理员";
        }
        // 必须清缓存：否则用户发完帖回到列表看不到自己的帖子，会以为发帖失败
        this.evictPreviewCache();
        // 约定：返回 null 才代表成功，Controller 会把它翻成 code=200 的 RestBean
        return null;
    }

    /**
     * 帖子列表：按分类/关键词筛选并分页，同时补齐作者名与互动计数。
     *
     * <p>每次调用固定发出 6 条 SQL，与每页条数无关：总数、本页数据、作者、点赞计数、
     * 收藏计数、分类元数据（10 行小表，一次取全量）。
     */
    @Override
    public PageVO<TopicPreviewVO> listTopics(int page, int size, Integer type, String typeCode, String keyword) {
        // 前端有两种入口：分类页传 typeCode（如 lost），广场顶部 chips 传数字 type
        // 这里把 typeCode 归一成 id，后面只维护一条过滤条件，避免两套 WHERE 逐渐漂移
        if ((type == null || type <= 0) && typeCode != null && !typeCode.isBlank()) {
            // 只在 type 缺省时才按 code 反查：两个参数同时给出时以数字 type 为准，避免互相覆盖
            TopicType resolved = this.findTypeByCode(typeCode);
            // 查不到 code 就保持 type 不动（等价于「全部」），不报错：脏 URL 不该让整页列表 500
            if (resolved != null) {
                // 命中就换成真实 id，后面的 WHERE 只认数字，不再保留第二套 code 分支
                type = resolved.getId();
            }
        }
        // 只缓存默认浏览路径：关键词搜索的结果基数大、命中率低，缓存收益为负
        boolean cacheable = keyword == null || keyword.isBlank();
        // 缓存键含分类与页码，type 为 null 时统一记作 0，避免出现 "topic:preview:null:1:10"
        String cacheKey = Const.FORUM_TOPIC_PREVIEW_CACHE + (type == null ? 0 : type) + ":" + page + ":" + size;
        if (cacheable) {
            // 必须用 TypeReference 保留泛型：传 Class 拿到的是 JSONObject 列表，取元素会 ClassCastException
            PageVO<TopicPreviewVO> cached =
                    cacheUtils.get(cacheKey, new TypeReference<PageVO<TopicPreviewVO>>() {});  // 匿名子类只用于携带泛型
            // 只有非 null 才算命中：空页也会被缓存成对象，不能用 null 语义判断是否缓存过
            if (cached != null) {
                return cached;  // 命中即返回，这一次请求连数据库连接都用不上
            }
        }

        // 分页参数直接用前端传来的 page/size，上下限由 Controller 上的校验注解保证
        Page<Topic> pageParam = new Page<>(page, size);
        // 用 Lambda 写法让字段名有编译期校验：实体字段改名时这里直接编译失败，而不是运行时 SQL 报错
        LambdaQueryWrapper<Topic> wrapper = new LambdaQueryWrapper<>();
        // 普通列表永远不返回被屏蔽的帖子
        // 管理端走 listAllTopics，故意不加这个条件，审核需要看到屏蔽帖
        wrapper.eq(Topic::getInvisible, 0);
        // 只有正数分类才拼条件：0 与负数都是前端「全部」的占位值，进 WHERE 会查出空页
        if (type != null && type > 0) {
            // type=0 是前端「全部」伪分类，只存在于前端，不能进 WHERE
            wrapper.eq(Topic::getType, type);
        }
        // 只搜标题不搜正文：正文是富文本 HTML，LIKE 既慢又容易命中标签本身
        if (keyword != null && !keyword.isBlank()) {
            // 先 trim 再拼：两端空白会让 LIKE '% 关键词%' 匹配不到，用户会以为搜索坏了
            wrapper.like(Topic::getTitle, keyword.trim());
        }
        // 置顶优先、同置顶内按时间倒序：top 是 0/1，倒序即置顶排前面
        wrapper.orderByDesc(Topic::getTop).orderByDesc(Topic::getTime);
        Page<Topic> result = this.page(pageParam, wrapper);  // count 由分页插件在同一次调用里带回

        List<Topic> records = result.getRecords();  // 本页实体，下面交给 toPreviews 批量补字段
        // 空页单独返回：toPreviews 在空集合上仍会白跑几条 SELECT，没必要
        if (records.isEmpty()) {
            // 空页也照常进缓存：翻到末页的场景会被重复请求，缓存一次能省掉一次 count
            return this.cacheAndReturn(cacheable, cacheKey,
                    PageVO.of(List.of(), result.getTotal(), result.getCurrent(), result.getSize(), result.getPages()));  // 不可变空集合，进缓存更安全
        }
        // total/current/size/pages 全部取自 MyBatis-Plus 的分页结果，不自己算，避免与插件口径不一致
        List<TopicPreviewVO> items = this.toPreviews(records);
        // 非空页统一走 cacheAndReturn：cacheable 为 false 时它只返回、不写缓存
        return this.cacheAndReturn(cacheable, cacheKey,
                PageVO.of(items, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages()));
    }

    /**
     * 帖子详情：一次补齐分类元数据、作者（含隐私过滤）与点赞/收藏计数。
     * <p>屏蔽帖对非作者返回 null（Controller 转成 400「帖子不存在」），
     * 这样前端从错误文案上分不清「被删除」与「被屏蔽」，屏蔽不等于告知用户内容被处理过。
     *
     * @param id    帖子 id
     * @param uid   当前登录用户 id
     * @param admin 是否管理员：管理员可看屏蔽帖，审核需要
     * @return 详情 VO；不可见时返回 null
     */
    @Override
    public TopicDetailVO getTopicDetail(int id, int uid, boolean admin) {
        // 主键查询带回库里真实的 locked / invisible / extra，下面的判定全靠这一行
        Topic topic = this.getById(id);
        if (topic == null) {
            return null;  // 不存在的 id 与「无权查看」共用一个返回值，前端文案才不会泄露区别
        }
        // 被屏蔽的帖子：只有作者本人和管理员能看
        if (topic.getInvisible() != null && topic.getInvisible() == 1 && topic.getUid() != uid && !admin) {
            return null;  // 对外表现为「帖子不存在」，避免用户靠反复试探确认内容被处理过
        }
        // 分类可能已被管理员删除，下面所有取用都要先判空并给默认文案
        TopicType type = topicTypeMapper.selectById(topic.getType());
        // 反射拷贝同名字段，VO 上缺字段会静默跳过，新增字段时两边都要加
        TopicDetailVO vo = topic.asViewObject(TopicDetailVO.class);
        vo.setTypeName(type != null ? type.getName() : "未分类");  // 分类被删时仍要能显示详情
        vo.setTypeCode(type != null ? type.getCode() : null);  // code 为空时前端不渲染分类标签
        // extra 在库里是 JSON 文本，前端要对象；解析失败按「无扩展字段」处理，不让历史脏数据炸详情页
        vo.setExtra(this.parseExtra(topic.getExtra()));
        // 用 Boolean.TRUE.equals 而不是直接拆箱：老数据里 anonymous 可能是 null
        boolean anonymous = type != null && Boolean.TRUE.equals(type.getAnonymous());
        // self 决定匿名帖要不要对「我自己」隐藏作者，作者本人要能编辑和删除自己的帖子
        boolean self = topic.getUid() != null && topic.getUid() == uid;
        // 作者信息同时受隐私开关与匿名影响，判定统一收在 buildAuthor 里，这里不再重复判断
        TopicAuthorVO author = this.buildAuthor(topic.getUid(), anonymous, self);
        vo.setAuthor(author);
        // 冗余写一份用户名/头像：前端详情页顶部直接用，不必再往 author 里摸一层
        vo.setUsername(author.getUsername());
        vo.setAvatar(author.getAvatar());  // 匿名时 buildAuthor 已换成匿名占位头像
        if (anonymous && !self) {
            // 匿名帖：除作者本人外，谁看都是「匿名同学」
            vo.setUid(null);  // 只清 uid，作者昵称等已在 buildAuthor 里替换掉
        }
        // 计数用 count(*) 现算：帖子量小，比额外维护冗余计数字段更不容易与真实互动数据对不上
        vo.setLikeCount(Math.toIntExact(likeMapper.selectCount(new LambdaQueryWrapper<TopicInteractLike>()
                .eq(TopicInteractLike::getTid, id))));  // tid 上有索引，单帖计数代价可忽略
        vo.setCollectCount(Math.toIntExact(collectMapper.selectCount(new LambdaQueryWrapper<TopicInteractCollect>()
                .eq(TopicInteractCollect::getTid, id))));
        return vo;  // 评论与通知不在这里查，详情页按需另发请求，避免详情接口越滚越重
    }

    /**
     * 编辑帖子：只有作者本人、帖子未锁定、账号未被禁言时才能改。
     * <p>用 {@code update().set(...)} 显式列出要改的列，而不是查出实体改完再 updateById：
     * 后者会把整行写回，管理员同时置顶/屏蔽时会被这次编辑覆盖掉。
     * <p>编辑也要过敏感词：否则「先发正常内容、过几分钟再改成违规内容」就绕过了发帖那道闸。
     *
     * @param uid 当前登录用户 id
     * @param vo  帖子 id、标题、正文、分类、扩展字段
     * @return null 表示成功，否则是错误文案
     */
    @Override
    public String updateTopic(int uid, UpdateTopicVO vo) {
        // 封禁检查放在权限检查之前：被封禁的账号连「这条帖子归谁」都不该拿到答复
        Account actor = accountMapper.selectById(uid);
        if (actor != null && actor.isBanned()) {
            return "您的账号已被封禁，请联系管理员";
        }
        // 新分类必须存在：允许改分类，但目标分类不能是已删除或伪造的 id
        TopicType type = topicTypeMapper.selectById(vo.getType());
        if (type == null) {
            return "帖子分类不存在";  // 目标分类被删时直接拒绝，不猜测「退回未分类」
        }
        // 先确认帖子存在再比 uid：帖子被删和「不是作者」要用不同文案，用户才知道去找谁
        Topic topic = this.getById(vo.getId());
        if (topic == null) {
            return "帖子不存在";  // 与详情口径一致：不区分「已删」与「被屏蔽」
        }
        // 只允许作者改：管理员走管理端的置顶/锁定/屏蔽接口，不经过这里
        if (!topic.getUid().equals(uid)) {
            return "无权编辑此帖子";  // 管理员从这个入口也改不了别人的帖子，权限边界只有一处
        }
        // 锁定优先于禁言判断：锁定是管理员针对这条帖子的处置，提示要更具体
        if (topic.getLocked() != null && topic.getLocked() == 1) {
            return "帖子已被锁定，无法编辑";
        }
        // 禁言是账号级写限制，与发帖接口保持同一口径，避免两个入口提示互相矛盾
        if (actor != null && actor.isMute()) {
            return "您已被禁言，无法编辑帖子";
        }
        // 内容合规与发帖同一套词表：编辑是「事后替换正文」的通道，不查就等于只有发帖有闸
        if (sensitiveWordFilter.hit(vo.getTitle()) || sensitiveWordFilter.hit(vo.getContent())) {
            return "内容含有违规信息，请修改后再保存";
        }
        // 只 set 用户能改的四列；top/locked/invisible 属于管理端，绝不能让编辑器顺手带过去
        boolean updated = this.update()
                .set("title", vo.getTitle())  // 用字符串列名而非实体 set：链式 update 不经过实体对象
                .set("content", contentSanitizer.sanitize(vo.getContent()))
                // extra 以库里旧值做继承：单纯改正文不应该把「已找回」状态冲掉
                .set("type", vo.getType())  // 换分类会连带影响匿名与字段白名单，extra 按新分类重整
                .set("extra", this.normalizeExtra(type, vo.getExtra(), topic.getExtra()))
                .eq("id", vo.getId())  // 主键条件不能省，漏掉就是全表更新
                .update();  // 返回 false 表示匹配 0 行
        // update 返回 false 表示匹配到 0 行，通常是并发删除；这种情况要明说失败，别静默当成功
        if (!updated) {
            return "编辑失败，请联系管理员";  // 让用户刷新确认，而不是回一个假的成功
        }
        // 标题与分类都可能变了，缓存的列表项会与实际不符
        this.evictPreviewCache();
        return null;  // 约定：null 代表成功
    }

    /**
     * 作者删帖：先清子表（评论/点赞/收藏）再删主表，整体在一个事务里。
     * <p>库表没有建外键，级联完全靠这里手写；漏一张表就会留下孤儿数据，
     * 表现为「帖子没了但我的收藏里还有一条点不开的记录」。
     * <p>没有做「软删除」是刻意的：删掉就是删掉，回收站属于产品需求之外的复杂度。
     *
     * @param uid 当前登录用户 id
     * @param id  帖子 id
     * @return null 表示成功，否则是错误文案
     */
    @Override
    @Transactional
    public String deleteTopic(int uid, int id) {
        // 封禁账号连删自己的帖子也要拦住：封禁意味着账号被冻结，写操作一律不许
        Account actor = accountMapper.selectById(uid);
        if (actor != null && actor.isBanned()) {
            return "您的账号已被封禁，请联系管理员";  // 封禁账号没有任何写入口，这里不例外
        }
        // 与编辑接口同样的顺序：先封禁、再取帖子、最后比作者；区别只是这里还要级联清子表
        Topic topic = this.getById(id);
        if (topic == null) {
            return "帖子不存在";  // 重复删除时给同一句提示，前端刷新列表即可
        }
        // 先判作者再动子表：非作者不能通过「删失败」的差异推断帖子是否存在
        if (!topic.getUid().equals(uid)) {
            return "无权删除此帖子";  // 管理端走 adminDeleteTopic，那里不判作者
        }
        // 用 tid 条件删除整批评论，包括所有层级的回复；孤儿回复会随 root_id 一起消失
        commentMapper.delete(new LambdaQueryWrapper<com.myproject.entity.dto.Comment>()
                .eq(com.myproject.entity.dto.Comment::getTid, id));  // 全限定名是为了和 VO 里的 Comment 区分
        // 点赞记录不删的话，帖子 id 被复用后别人会莫名「已点赞」
        likeMapper.delete(new LambdaQueryWrapper<TopicInteractLike>()
                .eq(TopicInteractLike::getTid, id));  // 只按 tid，uid 维度无需关心
        // 收藏同理：不清理会让「我的收藏」里出现打不开的条目
        collectMapper.delete(new LambdaQueryWrapper<TopicInteractCollect>()
                .eq(TopicInteractCollect::getTid, id));
        if (!this.removeById(id)) {
            return "删除失败，请联系管理员";  // 主表没删掉，事务回滚会把上面三张表恢复
        }
        // 事务回滚时这行已经执行过，但缓存只是「提前失效」，多删一次没有副作用
        this.evictPreviewCache();
        return null;  // 约定：null 代表成功
    }

    /**
     * 失物招领的「标记已找回 / 重新开启」。
     * <p>只改 extra 里的 status，不新增表列；因此 status 只能通过这个接口改 ——
     * 编辑帖子时 {@link #normalizeExtra} 会主动跳过它并从旧值继承，避免被前端随手改掉。
     *
     * @param status 只认 "resolved"，其余任何值（含 null）都按 "open" 处理
     */
    @Override
    public String updateStatus(int uid, int id, String status) {
        // 封禁是账号级冻结，连改「已找回」这种小动作也要拦，否则等于给封禁账号留了一个写入口
        Account actor = accountMapper.selectById(uid);
        if (actor != null && actor.isBanned()) {
            return "您的账号已被封禁，请联系管理员";
        }
        // 帖子不存在与无权操作分成两句文案：前者说明帖子被删了，后者说明不是本人
        Topic topic = this.getById(id);
        if (topic == null) {
            return "帖子不存在";  // 帖子被删后没有可以改状态的对象，也没必要留半截 extra
        }
        // 状态跟着帖子归属走，只有作者能改；管理员改状态走的是编辑接口之外的处置流程
        if (!topic.getUid().equals(uid)) {
            return "无权操作此帖子";  // 「已找回」是作者自己的记录，别人不能代改
        }
        // 按分类 code 而不是 name 判断：name 是给管理员改文案用的，code 才是稳定标识
        TopicType type = topicTypeMapper.selectById(topic.getType());
        if (type == null || !"lost".equals(type.getCode())) {
            return "只有失物招领支持该操作";  // 分类被删时也走这句，不猜它原本属于哪一类
        }
        // 老帖可能没有 extra（功能上线前发的），这时从空对象开始，不为 null 单独开分支
        JSONObject extra = this.parseExtra(topic.getExtra());
        if (extra == null) {
            extra = new JSONObject();  // 新对象只承载 status 一个键，写回不会覆盖别的扩展字段
        }
        // 三态收敛成两态：把非法值当 open，不用抛错打扰用户
        extra.put("status", "resolved".equals(status) ? "resolved" : "open");
        // 只更新 extra 一列，其余字段（标题/正文/置顶）保持不动
        this.update().set("extra", extra.toJSONString()).eq("id", id).update();  // 不动 time，避免「已找回」把帖子顶到列表前面
        // 列表上有「已找回」标记，必须清缓存
        this.evictPreviewCache();
        return null;  // 约定：null 代表成功
    }

    /**
     * 我的收藏：按收藏时间倒序，跳过已删除与被屏蔽的帖子。
     * <p>分三步是为了避开 N+1：先取收藏记录，再一次性 listByIds 拿帖子，最后按收藏顺序重排，
     * 而不是对着每条收藏去 selectById。
     */
    @Override
    public List<TopicPreviewVO> listCollects(int uid) {
        // 排序交给数据库：收藏量再大也只回传当前用户的行
        List<TopicInteractCollect> collects = collectMapper.selectList(
                new LambdaQueryWrapper<TopicInteractCollect>()
                        .eq(TopicInteractCollect::getUid, uid)  // uid 上有索引，只扫自己那几行
                        .orderByDesc(TopicInteractCollect::getTime));  // 最近收藏排最前
        if (collects.isEmpty()) {
            // 没有收藏直接返回空集合，省掉后面建索引和预览构建两次开销
            return List.of();
        }
        List<Integer> tids = collects.stream().map(TopicInteractCollect::getTid).toList();  // 只取帖子 id，够 listByIds 用
        // 按 id 建索引供下面的排序查找；(a, b) -> a 只是防御重复 key 抛 IllegalStateException
        Map<Integer, Topic> topicMap = this.listByIds(tids).stream()
                .collect(Collectors.toMap(Topic::getId, t -> t, (a, b) -> a));  // 主键理论唯一，兜底只为不抛异常
        // 保持「收藏时间倒序」，跳过已被作者删除的帖子
        List<Topic> ordered = collects.stream()
                .map(c -> topicMap.get(c.getTid()))  // 找不到说明帖子已删，下面 filter 掉
                .filter(Objects::nonNull)
                // 屏蔽帖不出现在收藏列表里：与前台列表口径一致，否则等于绕过屏蔽
                .filter(t -> t.getInvisible() == null || t.getInvisible() == 0)  // null 是老数据，按可见处理
                .toList();
        return this.toPreviews(ordered);  // 交给批量构建，避免逐条查作者和计数
    }

    /**
     * 置顶帖列表（最多 10 条），给广场顶部的公告式栏位用。
     * <p>用 {@code last("LIMIT 10")} 而不是分页插件：这里只要一个固定上限，
     * 走分页会多一次 count 查询，而置顶帖本来就不会有第二页。
     */
    @Override
    public List<TopicTopVO> listTopTopics() {
        // 一次查完再在内存里映射：置顶最多 10 条，没必要包一层分页对象
        return this.list(new LambdaQueryWrapper<Topic>()
                        .eq(Topic::getTop, 1)  // top 只有 0/1 两种值，不用范围条件
                        // 被屏蔽的帖子即使置顶了也不能出现在这里
                        .eq(Topic::getInvisible, 0)
                        .orderByDesc(Topic::getTime)  // 同一批置顶里新的排前面
                        .last("LIMIT 10"))  // 直接拼 SQL 片段，省掉分页插件额外的那次 count
                .stream()
                .map(topic -> {  // 逐条转成轻量 VO，只要三个字段
                    // 只回 id/标题/时间：这是标题栏跳转用，不需要正文也不需要作者
                    TopicTopVO vo = new TopicTopVO();
                    vo.setId(topic.getId());  // 前端靠这个 id 跳详情
                    vo.setTitle(topic.getTitle());  // 过长由前端 CSS 截断，后端不裁
                    // 时间取发帖时间而不是置顶时间：标题栏要让读者知道「这是什么时候的帖子」
                    vo.setTime(topic.getTime());
                    return vo;  // 不要直接返回 Topic，会把正文一起塞进标题栏
                })
                .toList();  // 不可变列表，调用方不必担心被改
    }

    /**
     * 列表 / 收藏共用的预览构建：作者、分类、互动计数都批量查，避免 N+1。
     */
    private List<TopicPreviewVO> toPreviews(List<Topic> records) {
        // 默认不暴露匿名作者：这是普通用户视角
        return this.toPreviews(records, false);  // 单参数重载只是把「不揭匿名」固定下来
    }

    /**
     * 预览构建的实际实现：固定 4 条批量查询搞定任意条数（作者、分类、点赞计数、收藏计数）。
     *
     * @param records         帖子实体，按期望的展示顺序传入
     * @param revealAnonymous 管理端审核时传 true，匿名帖也显示真实作者
     * @return 与入参一一对应的预览 VO
     */
    private List<TopicPreviewVO> toPreviews(List<Topic> records, boolean revealAnonymous) {
        if (records.isEmpty()) {
            // 先挡住空列表：不然会拼出 in () 这种非法 SQL
            return List.of();
        }
        List<Integer> tids = records.stream().map(Topic::getId).toList();  // 计数查询要用这组 id
        // distinct 很重要：同一作者常有多帖，不去重会让 selectBatchIds 重复查同一个主键
        List<Integer> uids = records.stream().map(Topic::getUid).distinct().toList();
        // 作者批量取回后建 id→实体 索引，映射时不再查库
        Map<Integer, Account> authors = accountMapper.selectBatchIds(uids).stream()
                .collect(Collectors.toMap(Account::getId, a -> a, (a, b) -> a));  // 主键唯一，兜底只为不抛异常
        // 分类表只有十几行，直接全量取出当字典用，比 in (...) 还省一次拼 SQL
        Map<Integer, TopicType> types = topicTypeMapper.selectList(null).stream()
                .collect(Collectors.toMap(TopicType::getId, t -> t, (a, b) -> a));  // 同上，防脏数据重复
        // 两个计数各用一条 group by 查完本页所有帖子，避免 10 条帖子发 20 条 SQL
        Map<Integer, Integer> likeCounts = this.countLikesByTopic(tids);
        Map<Integer, Integer> collectCounts = this.countCollectsByTopic(tids);

        return records.stream().map(topic -> {  // 与入参顺序一致，调用方不必再排一次
            // 反射拷贝同名字段（id/标题/正文/uid/分类/时间/top/locked/invisible），下面只补派生字段
            TopicPreviewVO vo = topic.asViewObject(TopicPreviewVO.class);
            // 分类可能已被删：typeInfo 为 null 时统一显示「未分类」，不让列表整页报错
            TopicType typeInfo = types.get(topic.getType());  // 字典里查不到就是分类已被删
            vo.setTypeName(typeInfo != null ? typeInfo.getName() : "未分类");
            vo.setTypeCode(typeInfo != null ? typeInfo.getCode() : null);  // code 给前端做分类跳转
            // extra 一并下发：列表卡片要显示「已找回」之类的状态标记
            vo.setExtra(this.parseExtra(topic.getExtra()));  // 解析失败返回空对象，卡片按无标记处理
            if (typeInfo != null && Boolean.TRUE.equals(typeInfo.getAnonymous()) && !revealAnonymous) {
                // 列表页没有作者操作按钮，匿名帖直接不暴露 uid
                vo.setUid(null);  // 连 uid 都不下发，前端就没法反查作者
                vo.setUsername("匿名同学");  // 固定文案，不显示真实昵称
                vo.setAvatar(null);  // null 时前端渲染默认匿名头像
            } else {
                // 作者可能已注销
                Account author = authors.get(topic.getUid());
                vo.setUsername(author != null ? author.getUsername() : "未知用户");  // 账号没了但帖子还在
                // 头像为 null 时前端会渲染默认头像，所以这里不需要给兜底图片地址
                vo.setAvatar(author == null ? null : author.getAvatar());
            }
            // 正文不整段下发：摘要 + 封面足够列表展示，也顺带兼容早期 Delta 格式的正文
            vo.setPreview(contentPreview.preview(topic.getContent()));  // 纯文本摘要，供卡片显示
            vo.setCover(contentPreview.coverImage(topic.getContent()));  // 没有图片时返回 null，前端显示占位
            // getOrDefault 兜住「0 赞 0 收藏」：分组统计不会为没有互动的帖子产生行
            vo.setLikeCount(likeCounts.getOrDefault(topic.getId(), 0));
            vo.setCollectCount(collectCounts.getOrDefault(topic.getId(), 0));
            return vo;  // 每条帖子一个 VO，顺序跟 records 对齐
        }).toList();  // 流到此求值成不可变列表
    }

    /**
     * 详情页作者信息：匿名帖对非作者隐藏，其余字段按隐私开关过滤。
     */
    private TopicAuthorVO buildAuthor(int authorUid, boolean anonymous, boolean self) {
        // 先建空 VO，每个分支都至少填上 username，保证前端不会拿到半空对象
        TopicAuthorVO vo = new TopicAuthorVO();
        if (anonymous && !self) {
            vo.setUsername("匿名同学");  // 与列表页同一句文案，前端不用分场景判断
            // 提前返回：匿名帖连资料都不查，从源头保证不会泄漏任何真实字段
            return vo;
        }
        Account account = accountMapper.selectById(authorUid);  // 只有单个作者，直接走主键查询
        if (account == null) {
            // 账号被物理删除（注销）但帖子还在，不能因此让详情页 500
            vo.setUsername("未知用户");
            return vo;  // 缺资料也不抛异常，把能填的填完就返回
        }
        // id/用户名/头像属于公开基础信息，不受隐私开关控制
        vo.setId(account.getId());
        vo.setUsername(account.getUsername());  // 昵称是唯一必定下发的字段
        vo.setAvatar(account.getAvatar());  // 相对路径，前端拼 baseURL

        // 隐私开关以「隐藏名单」形式返回，这里逐字段做黑名单判断，新增隐私项只需改实体
        AccountPrivacy privacy = accountPrivacyService.accountPrivacy(authorUid);
        Set<String> hidden = Set.of(privacy.hiddenFields());  // 转成 Set，逐字段 contains 判断是 O(1)
        // 隐藏时置 null 而不是空串：前端统一显示「已隐藏或未填写」
        vo.setEmail(hidden.contains("email") ? null : account.getEmail());

        // 资料表可能整行不存在（只注册没填过资料的账号），此时除用户名外全部留空
        AccountDetails details = accountDetailsService.findAccountDetailsById(authorUid);
        if (details != null) {  // 没填过资料就没有这一行，整体跳过
            vo.setGender(hidden.contains("gender") ? null : details.getGender());
            vo.setPhone(hidden.contains("phone") ? null : details.getPhone());  // 手机号默认隐藏，需用户主动公开
            vo.setQq(hidden.contains("qq") ? null : details.getQq());
            vo.setWx(hidden.contains("wx") ? null : details.getWx());  // 微信号同理，按开关下发
            // 简介不做隐私开关：它本来就是写给外人看的自我介绍
            vo.setDesc(details.getDesc());
        }
        return vo;  // 至此所有可下发字段都已按隐私过滤完毕
    }

    /**
     * 管理端帖子列表：含屏蔽帖、含匿名帖的真实作者，按发帖时间倒序。
     * <p>故意不复用前台的 {@link #listTopics}：管理端不加分类过滤、不排除 invisible、
     * revealAnonymous 传 true，三项都不一样；强行复用会在以后加前台过滤条件时把审核入口改坏。
     */
    @Override
    public PageVO<TopicPreviewVO> listAllTopics(int page, int size, String keyword) {
        // 管理端不做缓存：数据量小，且管理员刚改完就要看到最新结果
        Page<Topic> pageParam = new Page<>(page, size);  // 只带页码和每页条数，排序在 wrapper 里给
        LambdaQueryWrapper<Topic> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            // 与前台同样的 trim 处理，避免管理员多打一个空格就搜不到
            wrapper.like(Topic::getTitle, keyword.trim());
        }
        // 不加 orderByDesc(top)：管理员按时间浏览，置顶高亮在界面上单独标注
        wrapper.orderByDesc(Topic::getTime);
        Page<Topic> result = this.page(pageParam, wrapper);  // count 由分页插件在同一次调用里带回
        return PageVO.of(this.toPreviews(result.getRecords(), true),  // true：审核要看匿名帖的真实作者
                result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /**
     * 管理端删帖：不校验作者，先清子表再删主表。
     * <p>与 {@link #deleteTopic} 的唯一差别就是省掉权限检查，所以同样必须挂事务。
     */
    @Override
    @Transactional
    public void adminDeleteTopic(int id) {
        // 子表清理顺序与作者删帖保持一致，方便日后提取公共方法
        commentMapper.delete(new LambdaQueryWrapper<com.myproject.entity.dto.Comment>()
                .eq(com.myproject.entity.dto.Comment::getTid, id));  // 评论必须最先清，否则外键/树会留孤儿
        likeMapper.delete(new LambdaQueryWrapper<TopicInteractLike>()
                .eq(TopicInteractLike::getTid, id));  // 点赞记录按 tid 整批删，不逐条查
        collectMapper.delete(new LambdaQueryWrapper<TopicInteractCollect>()
                .eq(TopicInteractCollect::getTid, id));  // 收藏同理，删帖后收藏列表不该再指向它
        // 不判 removeById 的返回值：管理端重复点删除也应该提示成功，幂等更符合直觉
        this.removeById(id);
        this.evictPreviewCache();  // 帖子从管理端消失后，前台列表缓存也必须失效
    }

    /**
     * 置顶 / 取消置顶。
     * <p>只 set 一列：管理员可能同时在不同页面操作置顶与屏蔽，整行 update 会互相覆盖。
     */
    @Override
    public void setTopicTop(int id, boolean top) {
        this.update().set("top", top).eq("id", id).update();  // 单列更新，链式调用一次 SQL 搞定
        // 置顶改变列表排序，必须清缓存
        this.evictPreviewCache();
    }

    /**
     * 锁定 / 解锁：锁定的帖子禁止评论与编辑（作者也不行），但正文仍可浏览。
     */
    @Override
    public void setTopicLocked(int id, boolean locked) {
        // locked 只影响写操作，不改变列表排序，但列表上要显示「已锁定」标签，所以同样清缓存
        this.update().set("locked", locked).eq("id", id).update();  // 只动 locked 一列
        this.evictPreviewCache();  // 列表上的「已锁定」标签来自缓存，也要跟着变
    }

    /**
     * 屏蔽 / 取消屏蔽：屏蔽帖对普通用户从列表、收藏、置顶里消失，详情返回「不存在」。
     */
    @Override
    public void setTopicInvisible(int id, boolean invisible) {
        // 只 set invisible 一列，避免把管理员刚才设置的置顶状态盖回去
        this.update().set("invisible", invisible).eq("id", id).update();  // 单列更新，不整行覆盖
        this.evictPreviewCache();  // 屏蔽后列表要少一条，缓存必须立刻失效
    }

    /**
     * 管理端改帖子分类。
     * <p>不改 extra：改分类后原有的结构化字段可能不再属于新分类的白名单，
     * 但直接清空会让作者填过的信息凭空消失，所以保留，由下次编辑时的 normalizeExtra 按新白名单裁剪。
     */
    @Override
    public String changeTopicType(int id, int type) {
        // 目标分类必须存在，否则会把帖子挂到一个查不出名字的分类上
        if (topicTypeMapper.selectById(type) == null) {
            return "分类不存在";
        }
        this.update().set("type", type).eq("id", id).update();  // 只改分类列，extra 原样保留
        // 分类决定列表筛选归属，旧分类的缓存页和新分类的缓存页都脏了
        this.evictPreviewCache();
        return null;  // 约定：null 代表成功
    }

    /**
     * 新建分类。
     * <p>code 是前端路由参数和 extra 白名单的键，必须稳定唯一；这里先做应用层查重给出友好文案，
     * 真正的唯一性由库里的 {@code uk_topic_type_code} 兜底（并发下可能两条都通过查重）。
     */
    @Override
    public String createTopicType(TopicTypeCreateVO vo) {
        // code 必须 trim：用户复制粘贴常带首尾空格，不 trim 会出现看起来一样却查不到的 code
        String code = vo.getCode().trim();
        Long exists = topicTypeMapper.selectCount(new LambdaQueryWrapper<TopicType>()
                .eq(TopicType::getCode, code));  // count 比 selectOne 便宜，也不需要实体
        if (exists != null && exists > 0) {
            return "code 已存在，请换一个";  // 应用层先查重，给用户一句能看懂的提示
        }
        // 逐个字段显式赋值，而不是让前端 VO 直接映射成实体：id 必须留给自增
        TopicType type = new TopicType();
        type.setCode(code);  // code 只在这里写入，之后编辑接口不给改
        // 分类名同样 trim，末尾空格会在下拉框里显示成不对齐的空隙
        type.setName(vo.getName().trim());
        type.setDesc(vo.getDesc());  // 描述可空，前端不填就存 null
        type.setColor(vo.getColor());  // 颜色只是标签配色，不做格式校验
        // 前端可能传 null：用 Boolean.TRUE.equals 把 null 收敛成 false，避免拆箱 NPE
        type.setAnonymous(Boolean.TRUE.equals(vo.getAnonymous()));
        topicTypeMapper.insert(type);  // 不判影响行数，主键冲突会由唯一索引抛出
        return null;  // 约定：null 代表成功
    }

    /**
     * 修改分类：name/desc/color/anonymous 可改，code 不可改。
     */
    @Override
    public String updateTopicType(TopicTypeUpdateVO vo) {
        // 先查后改：只更新 VO 里带来的四个字段，其余列（含 code）保持库里的原值
        TopicType type = topicTypeMapper.selectById(vo.getId());
        if (type == null) {
            return "分类不存在";
        }
        // code 是稳定标识，创建后不允许改，避免前端路由和历史数据对不上
        type.setName(vo.getName().trim());  // 名称可以改，前端下拉框显示的就是它
        type.setDesc(vo.getDesc());
        type.setColor(vo.getColor());  // 配色改完，列表上的标签颜色立即跟着变
        // 改成匿名的瞬间，该分类下所有帖子在别人眼里都会变成「匿名同学」，这是预期行为
        type.setAnonymous(Boolean.TRUE.equals(vo.getAnonymous()));
        topicTypeMapper.updateById(type);  // 整行更新：上面已读出原实体，未改的列保持库里原值
        return null;  // 约定：null 代表成功
    }

    /**
     * 删除分类：分类下还有帖子时拒绝，防止帖子变成「无分类孤儿」。
     */
    @Override
    public String deleteTopicType(int id) {
        // 用 count 而不是取一条数据的 exists 写法：需要的就是数量本身，语义更直接
        Long used = this.count(new LambdaQueryWrapper<Topic>().eq(Topic::getType, id));
        if (used != null && used > 0) {
            return "该分类下还有帖子，不能删除";  // 让管理员先把帖子改到别的分类
        }
        // 只删分类这一行，不碰帖子表的任何数据：上面的 count 已经保证这个分类下没有帖子
        topicTypeMapper.deleteById(id);
        return null;  // 约定：null 代表成功
    }

    /**
     * 按 code 反查分类，找不到返回 null（调用方负责决定是否忽略）。
     * <p>加 {@code LIMIT 1} 是防御性的：code 上有唯一索引，正常最多一条，
     * 但历史数据若因迁移出现过重复，selectOne 会直接抛异常。
     */
    private TopicType findTypeByCode(String code) {
        return topicTypeMapper.selectOne(new LambdaQueryWrapper<TopicType>()
                .eq(TopicType::getCode, code)  // 按 code 精确匹配，不做 like
                .last("LIMIT 1"));  // 防御重复 code：有它就不会抛 TooManyResults
    }

    /**
     * 按分类白名单过滤 extra，存成 JSON 文本。
     * 只接受纯文本：jsoup 去标签 + 长度截断，避免把 HTML 塞进结构化字段。
     * <p>没用到的键直接丢弃而不是报错：前端表单常常把整张表单都提交上来，
     * 多余键属于正常现象，拒绝保存反而让用户莫名其妙。
     *
     * @param type         帖子所属分类，决定白名单与是否补 status
     * @param extra        前端提交的原始键值对
     * @param existingExtra 库里已有的 extra 文本，用于继承「已找回」状态；新建时传 null
     * @return JSON 文本；过滤后为空时返回 null，让列保持 NULL 而不是 {@code "{}"}
     */
    private String normalizeExtra(TopicType type, Map<String, Object> extra, String existingExtra) {
        // 分类为空说明调用方没查到分类，此时无法确定白名单，只能不存
        if (type == null) {
            return null;
        }
        // getOrDefault 而不是 get：没配白名单的分类（如表白墙）得到空集合，行为退化成「忽略全部字段」
        Set<String> allowed = EXTRA_KEYS.getOrDefault(type.getCode(), Set.of());
        JSONObject result = new JSONObject();
        if (extra != null) {
            // 按白名单遍历而不是遍历入参：这样前端多传的键永远不会进库，天然免疫参数污染
            for (String key : allowed) {
                if ("status".equals(key)) {
                    // status 由专用接口维护，编辑时跳过，交给下面的继承逻辑
                    continue;
                }
                Object raw = extra.get(key);  // 入参可能是 null，上面已判过，这里安全
                if (raw == null) {
                    // 表单里没填的字段前端会传 null，跳过即可
                    continue;
                }
                // String.valueOf 兼容前端传数字/布尔的情况；trim 去掉误输入的首尾空白
                String value = String.valueOf(raw).trim();
                if (value.isEmpty() || "null".equalsIgnoreCase(value)) {
                    // 字符串 "null" 是前端把 null 拼进表单的常见产物，等同于没填
                    continue;
                }
                // Safelist.none() 表示一个标签都不留，同时把 &lt; 之类的实体还原成纯文本
                value = Jsoup.clean(value, Safelist.none()).trim();
                if (value.isEmpty()) {
                    // 整段都是标签（如 <b></b>）时清洗后为空，视为没填
                    continue;
                }
                if (value.length() > 120) {
                    // 截断到 120 字：这些字段是列表卡片上的短标签，不是正文
                    value = value.substring(0, 120);
                }
                result.put(key, value);  // 只有通过全部校验的值才写进结果
            }
        }
        // 失物招领的 status 只能通过专用接口改，编辑时保留原状态
        if ("lost".equals(type.getCode())) {
            JSONObject old = this.parseExtra(existingExtra);  // 老数据没有 extra 时这里是 null
            // 老帖没有 extra 时 old 为 null，此时按「未找回」初始化，前端状态标签才有值可用
            String status = old == null ? null : old.getString("status");
            // 只认 resolved，其余（含 null、脏数据）一律 open
            result.put("status", "resolved".equals(status) ? "resolved" : "open");
        }
        return result.isEmpty() ? null : result.toJSONString();  // 空对象存 null，列上不出现 "{}"
    }

    /**
     * 把库里的 extra 文本解析成对象。
     * <p>解析失败一律返回 null 而不是抛出：extra 是历史列，脏数据不应该让列表和详情打不开。
     */
    private JSONObject parseExtra(String extra) {
        if (extra == null || extra.isBlank()) {
            // 空串与空白串都按「没有扩展字段」处理，避免 fastjson 报错
            return null;
        }
        try {
            return JSONObject.parseObject(extra);  // 正常数据就是一个扁平 JSON 对象
        } catch (Exception e) {
            // 静默降级：这里没有 request 上下文，记日志意义不大，前端会按「无 extra」渲染
            return null;
        }
    }

    /**
     * 一次查询统计多个帖子的点赞数，避免逐条统计
     */
    private Map<Integer, Integer> countLikesByTopic(List<Integer> tids) {
        // 这里必须用字符串列名的 QueryWrapper：selectMaps 要拿聚合别名 cnt，Lambda 写法不支持
        QueryWrapper<TopicInteractLike> wrapper = new QueryWrapper<TopicInteractLike>()
                .select("tid", "count(*) as cnt")  // 只要分组键和计数两列
                .in("tid", tids)  // 一次覆盖本页所有帖子
                .groupBy("tid");  // 按帖子分组，一条 SQL 出全部分组的计数
        return this.toCountMap(likeMapper.selectMaps(wrapper));  // selectMaps 直接拿 Map，不需要实体
    }

    /**
     * 一次查询统计多个帖子的收藏数，避免逐条统计
     */
    private Map<Integer, Integer> countCollectsByTopic(List<Integer> tids) {
        // 结构与 countLikesByTopic 完全对称，只是换了表；两张表的互动口径要一直保持一致
        QueryWrapper<TopicInteractCollect> wrapper = new QueryWrapper<TopicInteractCollect>()
                .select("tid", "count(*) as cnt")  // 与点赞统计列完全一致，前端拿到的结构也一致
                .in("tid", tids)
                .groupBy("tid");  // 一次分组统计完本页所有帖子
        return this.toCountMap(collectMapper.selectMaps(wrapper));  // 复用同一套 Map 转换逻辑
    }

    /**
     * 把 selectMaps 查出的 {@code [{tid, cnt}]} 转成 tid → 计数 的映射。
     * <p>取值时要做 instanceof 判断：不同 JDBC 驱动/版本里 count 的返回类型可能是 Long 也可能是 BigInteger，
     * 直接强转会 ClassCastException。
     */
    private Map<Integer, Integer> toCountMap(List<Map<String, Object>> rows) {
        Map<Integer, Integer> map = new HashMap<>();
        for (Map<String, Object> row : rows) {  // 分组结果行数 = 有互动的帖子数，最多等于本页条数
            Object tid = row.get("tid");  // 分组键，驱动里一般是 Integer 或 Long
            Object cnt = row.get("cnt");  // 聚合值，类型由驱动决定，不能直接强转
            // 类型不符的行直接跳过，宁可少一个计数也不让整页列表 500
            if (tid instanceof Number t && cnt instanceof Number c) {
                map.put(t.intValue(), c.intValue());  // 统一收窄成 int，与 VO 字段类型对齐
            }
        }
        return map;  // 空表返回空 Map，调用方 getOrDefault 兜 0
    }

    /**
     * 条件写入列表缓存并原样返回，避免在多个 return 点重复写缓存逻辑。
     */
    private PageVO<TopicPreviewVO> cacheAndReturn(boolean cacheable, String cacheKey, PageVO<TopicPreviewVO> vo) {
        // 搜索请求不写缓存（见 listTopics 里的 cacheable 说明），这里只做统一收口
        if (cacheable) {
            // 过期时间用常量而不是请求参数：缓存策略要全局一致，不能被单次调用改掉
            cacheUtils.set(cacheKey, vo, PREVIEW_CACHE_MINUTES, TimeUnit.MINUTES);
        }
        return vo;  // 无论写没写缓存，都原样返回给 Controller
    }

    /**
     * 帖子内容发生变化（发布 / 编辑 / 删除 / 状态变化）后清空列表缓存。
     *
     * <p>这里整类清除而不做精确失效：一个分类下最多只有几页，
     * 而要精确算出「这条帖子影响了哪些分页」需要额外维护映射，复杂度远高于收益。
     */
    private void evictPreviewCache() {
        // 按前缀删 key，缓存键里带分类与页码，无法枚举出全部具体 key
        cacheUtils.deleteByPrefix(Const.FORUM_TOPIC_PREVIEW_CACHE);
    }
}
