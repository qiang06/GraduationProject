package com.myproject.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.myproject.entity.dto.Topic;
import com.myproject.entity.vo.request.CreateTopicVO;
import com.myproject.entity.vo.request.TopicTypeCreateVO;
import com.myproject.entity.vo.request.TopicTypeUpdateVO;
import com.myproject.entity.vo.request.UpdateTopicVO;
import com.myproject.entity.vo.response.PageVO;
import com.myproject.entity.vo.response.TopicDetailVO;
import com.myproject.entity.vo.response.TopicPreviewVO;
import com.myproject.entity.vo.response.TopicTopVO;

import java.util.List;

/**
 * 帖子读写服务（论坛主模块）。
 * <p>
 * 与 {@link TopicService} 的分工：{@code TopicService} 只管分类表 {@code db_topic_type}；
 * 本接口管帖子正文——发布、列表/详情、编辑删除、收藏、置顶，以及管理端的筛选、屏蔽/锁定/置顶
 * 与分类维护。
 * <p>
 * 业务规则（匿名、{@code extra} 白名单、锁帖、频率限制、预览缓存）都在
 * {@link com.myproject.service.impl.TopicPostServiceImpl} 里，接口只定义契约。
 *
 * <p>调用方分两组：用户端 {@code ForumController}（{@code /api/forum/create|list|detail|update|delete|
 * status|collects|top}，{@code uid} 全部从 JWT 解析）与管理端 {@code ForumAdminController}
 * （{@code /api/admin/forum/**}，需要 {@code ROLE_admin}）。本接口不判角色，权限由 URL 前缀兜住。
 *
 * <p>事务边界：只有 {@link #deleteTopic(int, int)} 与 {@link #adminDeleteTopic(int)} 挂了
 * {@code @Transactional}——它们要按顺序删评论、点赞、收藏、主表四张表，中途失败必须整体回滚。
 * 其余方法都是单条 SQL，硬加注解只是多一次提交。
 *
 * <p>缓存边界：帖子列表有 {@code topic:preview:} 前缀的 2 分钟缓存，
 * 任何会改变「列表上看到的内容或顺序」的操作（发帖、编辑、删帖、状态、置顶、锁定、屏蔽、改分类）
 * 都要清它，否则列表上的标题／「已找回」标签要等 2 分钟才变（坑 14）。
 *
 * <p>失败约定：返回 {@code String} 的方法用 {@code null} 表示成功、非 null 是可直接弹给用户的中文提示
 * （由 {@code ControllerUtils.messageHandle} 转 400）；返回 {@code void} 的管理端方法与所有查询方法
 * 不抛业务异常，靠「查不到就返回空列表 / null」表达失败。另外要注意：管理端「置顶／锁定／屏蔽」
 * 触发的那条 {@code system} 通知不是本层写的，而在 {@code ForumAdminController} 里发。
 */
public interface TopicPostService extends IService<Topic> {

    /**
     * 发布新帖。
     *
     * <p>校验顺序固定：分类存在 → 封禁／禁言（以库里状态为准，不看 token）→ 发帖频率
     * （同一账号 10 秒一帖）→ 正文白名单清洗 → {@code extra} 按分类白名单裁剪 → 落库 → 清列表缓存。
     * 新帖一律 {@code top/locked/invisible=0}，且不做软删除。
     *
     * @param uid 发帖人 id，由 Controller 从 JWT 取，前端无法伪造
     * @param vo  标题、正文 HTML、分类 id、分类扩展字段
     * @return 成功返回 {@code null}；失败返回中文提示（如「帖子分类不存在」「发帖过于频繁，请稍后再试」）
     */
    String createTopic(int uid, CreateTopicVO vo);

    /**
     * 分页查询帖子列表
     *
     * <p>过滤与排序：永久排除被屏蔽帖（{@code invisible=1}），置顶优先、同置顶内按时间倒序；
     * {@code keyword} 只匹配标题（正文是富文本 HTML，LIKE 既慢又会命中标签本身），传入前会 trim。
     * <b>type 与 typeCode 二选一</b>：{@code type} 为正数时以它为准，否则才用 {@code typeCode} 反查；
     * 查不到 code 时按「全部」处理而不是报错，脏 URL 不该让整页列表 500。
     *
     * <p>缓存：只有不带关键词的默认浏览路径会写 {@code topic:preview:<type>:<page>:<size>}（2 分钟，含空页）；
     * 关键词搜索命中率低、基数大，刻意不缓存。匿名帖在列表里的 {@code uid} 一律为 {@code null}（坑 13）。
     *
     * @param page     页码，从 1 开始；上下限由 Controller 的校验注解保证，本层不再修正
     * @param size     每页条数，同上
     * @param type     分类 ID，可为 null
     * @param typeCode 分类 code（lost/activity/...），type 为空时用它解析
     * @param keyword  标题关键词，null 或空白表示不过滤（也是唯一会影响缓存的分支）
     * @return 分页结果；没有数据时返回空列表且 {@code total=0}，不会是 {@code null}
     */
    PageVO<TopicPreviewVO> listTopics(int page, int size, Integer type, String typeCode, String keyword);

    /**
     * 查询详情；uid 用于判断匿名帖子的作者本人，admin 用于允许管理员查看被屏蔽帖子
     *
     * <p>「不存在」与「被屏蔽」共用同一个返回值 {@code null}（Controller 转 400「帖子不存在」），
     * 这样前端从文案上分不清帖子是被删了还是被处理过——屏蔽不该等于告知用户内容被处置。
     * 作者本人永远能看自己的帖子（否则没法编辑/删除），管理员为了审核也能看。
     *
     * <p>返回前会补齐三样东西：分类名/分类 code（分类被删时给「未分类」）、作者信息
     * （按 {@code db_account_privacy} 的隐藏名单过滤，匿名帖除作者外把 {@code uid} 置空）、
     * 点赞与收藏计数（{@code count(*)} 现算，不维护冗余计数字段）。评论不在这里查，详情页另发请求。
     *
     * @param id    帖子 id
     * @param uid   当前登录用户 id，也是「是不是作者」的判定依据
     * @param admin 是否管理员，true 时忽略 {@code invisible} 限制
     * @return 详情 VO；帖子不存在或对当前用户不可见时返回 {@code null}
     */
    TopicDetailVO getTopicDetail(int id, int uid, boolean admin);

    /**
     * 编辑帖子（仅作者本人）。
     *
     * <p>比发帖少一层频率限制，但多了两条状态检查：**锁定**的帖子作者也不能编辑（管理员先解锁），
     * 被**禁言**的账号同样不能编辑。非作者统一返回「无权编辑此帖子」，
     * 不用「帖子不存在」以外的差异化文案去泄露帖子是否存在。编辑成功后要清列表缓存（标题可能变了）。
     *
     * @param uid 当前登录用户 id，要与帖子的 {@code uid} 一致
     * @param vo  含 {@code id} 的编辑表单，正文同样过白名单
     * @return 成功返回 {@code null}；失败返回中文提示
     */
    String updateTopic(int uid, UpdateTopicVO vo);

    /**
     * 删除帖子（仅作者本人）。
     *
     * <p>库表没有外键，级联靠手写：评论（含所有层级回复）→ 点赞 → 收藏 → 主表，整体一个事务，
     * 漏一张表就会出现「帖子没了但我的收藏里还留着一条点不开的记录」。
     * 顺带清 {@code topic:preview:} 缓存。
     *
     * @param uid 当前登录用户 id，要求与作者一致
     * @param id  帖子 id
     * @return 成功返回 {@code null}；失败返回中文提示
     */
    String deleteTopic(int uid, int id);

    /**
     * 失物招领：作者标记已找回 / 撤销
     *
     * <p>只改 {@code extra} 里的 {@code status}，不新增表列；因此这是唯一能改这个状态的入口——
     * 编辑帖子时 {@code normalizeExtra} 会主动跳过 {@code status} 并沿用旧值，防止被表单随手覆盖。
     * 只更新 {@code extra} 一列且不动 {@code time}，否则「已找回」会把老帖顶到列表最前面。
     *
     * <p>三态收敛成两态：只有 {@code "resolved"} 被认作已找回，其余任何值（含 null）都写成 {@code "open"}，
     * 不抛错打扰用户。分类不是 {@code lost}（或分类已被删除）时返回「只有失物招领支持该操作」。
     *
     * @param uid    作者 uid，非作者返回「无权操作此帖子」
     * @param id     帖子 id
     * @param status 目标状态，只认 {@code "resolved"}
     * @return 成功返回 {@code null}；失败返回中文提示（帖子不存在 / 无权操作 / 分类不支持 / 账号被封禁）
     */
    String updateStatus(int uid, int id, String status);

    /**
     * 我的收藏：按收藏时间倒序返回帖子预览
     *
     * <p>分三步是为了避开 N+1：先按 {@code uid} 取收藏记录（时间倒序），再一次 {@code listByIds} 拿帖子，
     * 最后按收藏顺序重排。两步过滤是刻意的：帖子已被作者删除的跳过，被屏蔽（{@code invisible=1}）的也跳过——
     * 否则收藏列表会成为绕过屏蔽的后门。{@code invisible} 为 null 的老数据按可见处理。
     *
     * @param uid 当前登录用户 id
     * @return 帖子预览列表，没有收藏或全被过滤时返回空集合（不是 {@code null}）
     */
    List<TopicPreviewVO> listCollects(int uid);

    /**
     * 置顶帖子，最多 10 条
     *
     * <p>条件为 {@code top=1 AND invisible=0}，同一批置顶里按发帖时间倒序；用 {@code LIMIT 10} 截断而不是
     * 分页插件，因为置顶帖不会有第二页，走分页反而多一次 count。返回的是轻量 VO（只有 id/标题/时间），
     * 标题过长交给前端 CSS 截断，后端不裁。
     *
     * @return 置顶帖列表，没有置顶时返回空集合（不是 {@code null}）
     */
    List<TopicTopVO> listTopTopics();

    // ==================== 管理端 ====================

    /**
     * 管理端列表：包含被屏蔽帖子，作者信息不匿名
     *
     * <p>故意不复用前台的 {@code listTopics}：这里不按分类过滤、不排除 {@code invisible=1}、
     * 作者信息不解匿名（审核需要看到真实作者），三处口径都不一样，强行复用会在以后加前台过滤条件时
     * 把审核入口改坏。同样只搜标题，{@code keyword} 会先 trim。
     *
     * <p>不做缓存：管理员改完置顶/屏蔽就要立刻看到结果，缓存只会让人怀疑「操作没生效」。
     *
     * @param page    页码，从 1 开始
     * @param size    每页条数
     * @param keyword 标题关键词，null 或空白表示不过滤
     * @return 帖子分页结果，含被屏蔽帖
     */
    PageVO<TopicPreviewVO> listAllTopics(int page, int size, String keyword);

    /**
     * 管理端删帖：与作者删帖同样的级联顺序与事务，唯一区别是不校验作者。
     *
     * <p>故意不判 {@code removeById} 的返回值：管理员在列表上重复点删除也应该「成功」，
     * 幂等比报「帖子不存在」更符合后台的使用习惯。
     *
     * @param id 帖子 id，不存在时静默成功
     */
    void adminDeleteTopic(int id);

    /**
     * 置顶／取消置顶，最多 10 条。
     *
     * <p>只 {@code set top} 一列而不是整行更新：管理员可能同时在两个页面改置顶与屏蔽，
     * 整行覆盖会把对方刚改的字段打回去。置顶改变列表顺序，必须清预览缓存。
     *
     * @param id  帖子 id
     * @param top true 置顶，false 取消
     */
    void setTopicTop(int id, boolean top);

    /**
     * 锁定／解锁。
     *
     * <p>锁定只拦写操作：不能评论、作者也不能编辑，但正文仍可浏览（列表上会挂「已锁定」标签）。
     * 锁定不改变排序，可标签会出现在列表里，所以同样要清预览缓存。
     *
     * @param id     帖子 id
     * @param locked true 锁定，false 解锁
     */
    void setTopicLocked(int id, boolean locked);

    /**
     * 屏蔽／取消屏蔽。
     *
     * <p>屏蔽后该帖对普通用户从列表、收藏、置顶里全部消失，详情返回「帖子不存在」，
     * 评论接口返回空列表而不是报错（坑 16）；作者本人与管理员仍能看到。
     * 只改 {@code invisible} 一列，避免把管理员刚设置的置顶状态盖回去。
     *
     * @param id        帖子 id
     * @param invisible true 屏蔽，false 取消屏蔽
     */
    void setTopicInvisible(int id, boolean invisible);

    /**
     * 管理端改帖子分类。
     *
     * <p>不改 {@code extra}：原分类的结构化字段可能不在新分类的白名单里，但直接清空会让作者填过的
     * 信息凭空消失，所以原样保留，等下次编辑时再按新分类白名单裁剪。
     * 新旧分类的列表缓存都要清，否则帖子会同时出现在两个分类的缓存页里。
     *
     * @param id   帖子 id
     * @param type 目标分类 id，必须存在
     * @return 成功返回 {@code null}；分类不存在时返回「分类不存在」
     */
    String changeTopicType(int id, int type);

    /**
     * 新建分类。
     *
     * <p>{@code code} 是前端路由参数与 {@code extra} 白名单的键，必须唯一且创建后不可改：
     * 这里先查重给出友好文案，并发下靠库里的 {@code uk_topic_type_code} 兜底。
     * {@code code} 与 {@code name} 都会 trim，避免复制粘贴带空格导致「看起来一样却查不到」。
     *
     * @param vo 分类表单（code/name/desc/color/anonymous）
     * @return 成功返回 {@code null}；{@code code} 重复时返回「code 已存在，请换一个」
     */
    String createTopicType(TopicTypeCreateVO vo);

    /**
     * 修改分类：{@code name/desc/color/anonymous} 可改，{@code code} 不可改。
     *
     * <p>先查后改，只覆盖这四个字段，其余列保持库里的原值；把某个分类改成匿名后，
     * 该分类下所有帖子在别人眼里立刻变成「匿名同学」，这是预期行为而非副作用。
     *
     * @param vo 含 {@code id} 的分类表单（{@code code} 字段会被忽略）
     * @return 成功返回 {@code null}；分类不存在时返回「分类不存在」
     */
    String updateTopicType(TopicTypeUpdateVO vo);

    /**
     * 删除分类。
     *
     * <p>分类下还有帖子时直接拒绝（「该分类下还有帖子，不能删除」），否则帖子会变成查不出名字的
     * 无分类孤儿。只删分类这一行，不碰帖子表的任何数据。
     *
     * @param id 分类 id
     * @return 成功返回 {@code null}；分类非空时返回中文提示
     */
    String deleteTopicType(int id);
}
