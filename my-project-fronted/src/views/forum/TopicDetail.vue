<!--
  帖子详情（/index/topic/:id）—— 正文 + 作者面板 + 互动 + 多级评论。

  - 正文用 renderedContent 渲染：deltaToHtml() 兼容 jwt-1.0 时期遗留的 Quill Delta JSON（{"ops":[...]}），
    新帖子存的已经是 sanitize 后的 HTML，两种情况都能显示。
  - 作者面板的邮箱/微信/QQ/手机由后端按 db_account_privacy 过滤，被隐藏的字段是 null，
    统一显示 HIDDEN_TEXT（「已隐藏或未填写」），不要显示成空白。
  - 评论计数两个都要用对：commentTotal 是含所有层级回复的总数（标题「评论 (x)」），
    commentRootTotal 是顶层评论数（分页用）。comments 只是当前页的顶层评论，children 挂在 replies 里。
  - 标题滚出视口后右上角出现吸顶 banner：.banner-slot 用 position: sticky + height: 0 占位，
    再用 IntersectionObserver 监听标题元素，避免 banner 出现/消失时把正文顶动。
  - locked === 1 时作者也不能编辑/评论（模板里判 locked !== 1）；失物招领帖的「已找回」按钮只在 isLost() 且未解决时出现。
  - isOwner() 用 store.user.id === topic.uid 判断：匿名帖的后端只对非作者把 uid 置空（见 AGENTS.md 坑 13），
    作者本人拿到的仍是自己的 uid，所以照样能看到编辑/删除按钮。

  三段职责划分：script setup 只负责取数与状态机（详情/互动/评论三个请求各自独立），
  template 只做条件渲染（锁定、匿名、作者身份全用 computed/函数判，不写内联逻辑），
  style scoped 只负责视觉（吸顶槽高度、760px 两栏转单列、评论视觉缩进）。改布局不要动 script。
-->
<script setup>
// 本页自己组装的五个组件：卡片、发帖编辑器、分类标签、评论编辑器、递归评论项；后三个都是弹层，挂在模板末尾
import LightCard from "@/components/LightCard.vue";
import TopicEditor from "@/components/TopicEditor.vue";
import TopicTag from "@/components/TopicTag.vue";
import CommentEditor from "@/components/CommentEditor.vue";
import CommentItem from "@/components/CommentItem.vue";
// 框架侧一次取齐：图标、组合式 API、路由、全局 store；再往下只剩网络层与消息提示两块
import {ArrowLeft, ChatDotSquare, CollectionTag, Delete, Edit, EditPen, Female, Male, Star} from "@element-plus/icons-vue";
import {ref, computed, onMounted, onBeforeUnmount, nextTick, reactive, watch} from "vue";
import {useRoute, useRouter} from "vue-router";
import {useStore} from "@/store";
import {
    // 九个接口全是这一页在用的：读详情、拉评论、删评论、点赞收藏、改帖删帖
    apiForumCollect,
    apiForumCommentDelete,
    apiForumComments,
    apiForumDelete,
    apiForumDetail,
    // 互动与写操作：点赞收藏共用 interaction 这一份状态；改帖/删帖/改状态只在楼主视角下出现
    apiForumInteraction,
    apiForumLike,
    // 点赞与收藏都是 toggle 语义（后端只回最新状态）；改状态只给失物招领作者用，服务端自己也校验归属
    apiForumStatus,
    apiForumUpdate
} from "@/net/api";
import {ElMessage, ElMessageBox} from "element-plus";
import axios from "axios";

// 当前路由实例：唯一用途是取 params.id（字符串形式），不要拿它做跳转
const route = useRoute()
// 路由实例：删帖成功、详情失败都要跳回帖子广场，统一走 push 保留浏览器后退链
const router = useRouter()
// 全局 store：isOwner() 只用到 store.user.id，即当前登录用户的主键
const store = useStore()

// 帖子详情对象：含 title/content/type/typeCode/extra/uid/locked/top/author；null 表示还没拿到或不存在
const topic = ref(null)
// 详情请求进行中；初值 true 避免首屏先闪一下「帖子不存在」的兜底块
const loading = ref(true)
// 编辑抽屉开关，作为 TopicEditor 的 show prop
const editor = ref(false)
// 编辑回填数据（id/title/type/content/extra）；null 表示没有待编辑的帖子
const editData = ref(null)

// 文章标题滑出视口后，顶部出现吸顶导航条
// 指向正文标题 DOM：IntersectionObserver 观察的就是这个节点（模板里 ref="titleRef"）
const titleRef = ref(null)
// 标题是否已滚出视口；true 才渲染吸顶条
const showBanner = ref(false)
// 观察器实例。刻意用普通 let 而不是 ref：它不参与渲染，放进 ref 会被 Vue 包成响应式代理，disconnect 时容易拿错对象
let bannerObserver = null

/**
 * 建立（或重建）标题可见性观察器。
 * <p>路由在同一路由上换 id（如从相关推荐点进另一篇）时，标题 DOM 会被复用，
 * 因此每次都要先 disconnect 旧的再 observe 新节点，否则旧观察器会继续回调、banner 跟着上一篇的状态走。
 * <p>IntersectionObserver 在少数环境不存在（老内核、预渲染），此时静默返回：页面退化成「没有吸顶条」，
 * 正文与评论全部可用，不能因为一个装饰性特性把 mounted 打挂。
 */
function setupBannerObserver() {
    // 详情还没到（titleRef 为 null）或不支持该 API：直接放弃，watch 会在拿到数据后再调一次
    if (!titleRef.value || typeof IntersectionObserver === 'undefined') return
    // 换帖重挂前先断开，防止同一个节点被注册两次导致回调抖动
    bannerObserver?.disconnect()
    // threshold:0 —— 只要标题有一个像素还在视口内就算相交；回调里取反即「已滚出」
    bannerObserver = new IntersectionObserver(([entry]) => {
        // isIntersecting=true 表示标题还在屏幕上，此时不该出现吸顶条
        showBanner.value = !entry.isIntersecting
    }, {threshold: 0})
    // 只观察标题本身；LightCard 的高度变化不影响判断，比监听滚动事件省掉节流逻辑
    bannerObserver.observe(titleRef.value)
}

// 当前页的顶层评论列表；每条自带 replies（多级回复树），子回复不平铺在这里
const comments = ref([])
// 含所有层级回复的总数，标题「评论 (x)」用它（对应后端 allTotal）
const commentTotal = ref(0)
// 顶层评论数，只用于分页 total（对应后端 total）；和 commentTotal 混用会让页数算错
const commentRootTotal = ref(0)
// 总页数；只有 >1 才渲染分页器，单页时少一层视觉噪音
const commentPages = ref(0)
// 当前页码，从 1 开始，与后端 Page 的下标语义保持一致
const commentPage = ref(1)
// 评论请求中；既驱动 v-loading，也用来压住「暂无评论」空态（模板里 && !commentLoading）
const commentLoading = ref(false)
// 每页顶层评论条数，必须与后端 listComments 的 size 默认值一致，否则「新评论在第几页」会算错
const COMMENT_PAGE_SIZE = 10

// 发评论和回复共用一个富文本抽屉；quote 为 null 表示顶层评论
// quote 存的是被回复评论的整个对象（CommentItem 通过 @reply 抛上来）：要它的 id 填父评论，要作者名显示「回复 @xxx」
const commentEditor = reactive({show: false, quote: null})

// 作者在「账号安全设置」里隐藏的字段，后端会下发 null；统一用这句话提示
// 用 || 而不是 ?? —— 空字符串同样应显示占位文案，否则面板上会出现一行空白
const HIDDEN_TEXT = '已隐藏或未填写'
// 点赞/收藏的计数与当前用户状态；后端一次返回四个字段，切换后用返回值整体覆盖（不要自己 ++/--）
const interaction = ref({likeCount: 0, collectCount: 0, liked: false, collected: false})
// 点赞/收藏请求进行中；两个按钮共用一个开关，防止连点造成「点两次反而没点上」
const interactionLoading = ref(false)

/**
 * 拉取帖子详情。
 * <p>失败时（帖子不存在、被屏蔽、未登录过期）后端返回中文文案，这里 toast 后直接退回帖子广场：
 * 停在一个没有数据的详情页没有任何可操作内容。
 * <p>loading 的复位放在两个分支里各写一次，而不是用 finally —— 这是回调式接口，没有 await，
 * 放到外层会在请求还没回来时就提前收掉遮罩。
 */
function loadDetail() {
    // 直接取路由参数（字符串），后端按 Long 解析，前端不需要先转数字
    const id = route.params.id
    // 每次重进都先置 loading：编辑/改状态后刷新时，页面不会先显示旧内容再「跳」一下
    loading.value = true
    // 三回调接口：成功收数据、失败统一提示 + 收尾
    apiForumDetail(id, (data) => {
        // 详情整体替换而不是 merge：换帖时残留上一篇的 extra/author 是最容易出现的数据串台
        topic.value = data
        loading.value = false
    }, (message) => {
        // message 已是后端整理好的中文原因，直接透传，不再包一层「加载失败」
        ElMessage.warning(message)
        loading.value = false
        // 用 push 回首页而不是留空白页：用户仍可用浏览器后退回到来源列表
        router.push('/index')
    })
}

/**
 * 读取当前用户对这篇帖子的点赞/收藏状态与计数。
 * <p>详情接口里虽然也带计数，但那是「全站视角」的快照；这里单独取一次，保证换号或刷新后按钮高亮正确。
 */
function loadInteraction() {
    // 不判空也不兜底：失败时保持默认的 0/false，按钮仍可点，真出问题由点击时的后端校验兜住
    apiForumInteraction(route.params.id, data => interaction.value = data)
}

/**
 * 切换点赞 / 收藏。
 * <p>两个动作的返回体结构相同（最新计数 + 状态），所以用 kind 选函数，避免写两份几乎一样的回调。
 * <p>id 必须过一遍 Number()：接口签名要求数字，直接把路由里的字符串塞进 JSON 会被后端当成非法参数。
 */
function toggleInteraction(kind) {
    // 先置 loading（共用）：连点时按钮进入 loading 态，第二次点击被 Element Plus 直接吞掉
    interactionLoading.value = true
    // 三元选出具体接口函数；'like' 之外的任何值都走收藏，前端只有这两个入口
    const action = kind === 'like' ? apiForumLike : apiForumCollect
    // 成功后用后端返回值整体覆盖本地状态：并发或重复点击时以服务端为准，前端不自己算增量
    action(Number(route.params.id), data => {
        // 覆盖式赋值：liked/collected 与两个计数一起更新，避免按钮高亮和数字不同步
        interaction.value = data
        interactionLoading.value = false
    }, message => {
        // 失败（未登录过期、被禁言）也必须收 loading，否则按钮永远转圈，用户只能刷新页面
        ElMessage.warning(message)
        interactionLoading.value = false
    })
}

/**
 * 拉取当前页的顶层评论。
 * <p>返回体是 CommentPageVO：items 是本页顶层评论（各自的 replies 里挂后代）、
 * total 顶层数、allTotal 含回复总数、pages 总页数。四个字段分工见文件头注释，不要互相替代。
 * <p>用 `|| []` / `|| 0` 兜底：没有评论时后端可能给 null，直接赋给 ref 会让模板里的 .length 报错。
 */
function loadComments() {
    // 页码取 ref 的当前值：翻页时先改 commentPage 再调本函数，不在这里自增
    const id = route.params.id
    // 置 loading 让遮罩出现，同时压住空态文案（模板里判 comments.length === 0 && !commentLoading）
    commentLoading.value = true
    apiForumComments(id, commentPage.value, (data) => {
        // 只收顶层评论；子回复不改成一维列表，由 CommentItem 递归渲染才能保住层级
        comments.value = data.items || []
        // 顶层数给分页器当 total；用 allTotal 会让页数凭空多出一大截
        commentRootTotal.value = data.total || 0
        // 含回复的总数只上标题，不参与分页计算
        commentTotal.value = data.allTotal || 0
        commentPages.value = data.pages || 0
        commentLoading.value = false
    }, (message) => {
        // 锁定/屏蔽帖的评论接口对非作者返回空列表而不报错，能走到这里的多是网络或登录态问题
        ElMessage.warning(message)
        commentLoading.value = false
    })
}

/**
 * 分页器切页回调。
 * <p>el-pagination 已经通过 v-model:current-page 改过 commentPage，这里再赋一次是幂等的，
 * 但能保证「以回调参数为唯一真源」；随后重新请求这一页的顶层评论。
 */
function changeCommentPage(page) {
    // 以回调参数为准，避免 v-model 与事件顺序在极端情况下不一致
    commentPage.value = page
    // 重新拉这一页，成功后整体替换 comments（不做追加，避免上一页数据残留）
    loadComments()
}

/**
 * 打开评论抽屉。
 * @param quote 被回复的评论对象；不传（undefined/null）表示发顶层评论
 * <p>发顶层评论和回复共用一个抽屉，模板里 @reply 会把 CommentItem 的评论对象原样抛上来，
 * 点「写下你的评论」时则不传参数，走默认值 null。
 */
function openCommentEditor(quote = null) {
    // 存原对象而不是只存 id：编辑器还要拿作者名显示「回复 @xxx」
    commentEditor.quote = quote
    // 打开抽屉；CommentEditor 内部监听 show，自行重置内容并聚焦
    commentEditor.show = true
}

/**
 * 评论提交成功后的收尾：关抽屉、清回复目标、把列表刷到「能看到刚发的这条」的那一页。
 * <p>顶层评论按时间正序（旧→新）排列，所以新评论一定落在最后一页：页码用（顶层数+1）反推，
 * 不能直接 commentPage+1 —— 新评论可能正好开了新的一页，也可能就落在当前页。
 */
function onCommentSubmitted() {
    // 先记下是不是回复：下面会把 quote 清空，晚一步就判断不出来了
    const wasReply = !!commentEditor.quote
    // 先关抽屉：即使后面的刷新失败，用户也不会看到一个「已经提交过」的编辑器
    commentEditor.show = false
    // 清掉回复目标，下次点「写下你的评论」默认就是顶层评论
    commentEditor.quote = null
    if (wasReply) {
        // 回复挂当前页的顶层评论下，刷新当前页即可
        loadComments()
    } else {
        // 顶层评论按时间正序，新评论在最后一页
        // Math.max(1,...) 兜住首条评论：此时 commentRootTotal=0，(0+1)/10 向上取整仍是 1
        commentPage.value = Math.max(1, Math.ceil((commentRootTotal.value + 1) / COMMENT_PAGE_SIZE))
        // 切到算出来的页码并拉数据；后端会返回新的 total/allTotal，标题数字随之更新
        loadComments()
    }
}

/**
 * 删除评论（评论作者或楼主才有权）。
 * <p>后端会连带删除整棵子树，所以确认文案必须写明「它下面的回复也会一起删除」。
 * <p>页码回退只针对「删掉当前页最后一条顶层评论」这一种情况：删回复不改变顶层评论数，误退页会让用户莫名跳页。
 */
function deleteComment(id) {
    // confirm 返回 Promise：确定走 then、取消走 reject（catch 里必须空处理，否则控制台会多一条未捕获拒绝）
    ElMessageBox.confirm('确定要删除这条评论吗？它下面的回复也会一起删除。', '确认删除', {
        confirmButtonText: '确定',
        cancelButtonText: '取消',
        type: 'warning'
    }).then(() => {
        // 只在当前页顶层列表里找：回复的 id 不在 comments 里，所以 wasRoot 天然区分了「删顶层」和「删回复」
        const wasRoot = comments.value.some(c => c.id === id)
        apiForumCommentDelete(id, () => {
            // 成功提示放在刷新前：刷新会重设 loading，先提示用户才看得到反馈
            ElMessage.success('删除成功！')
            // 只有删掉最后一页最后一条顶层评论时才回退页码；
            // 删回复不会减少顶层评论数，不能误退页
            if (wasRoot && comments.value.length === 1 && commentPage.value > 1) {
                // 退一页：否则会停在一个已经不存在的页码上，后端返回空列表，看起来像「评论全没了」
                commentPage.value--
            }
            // 无论是否退页都重新拉一次，保证计数与树结构跟服务端一致
            loadComments()
        }, (message) => {
            // 既不是作者也不是楼主时后端 400，原因已写明，原样提示
            ElMessage.warning(message)
        })
    }).catch(() => {})
}

/**
 * 把后端下发的 MinIO 相对路径拼成可访问的图片地址。
 * <p>库里存的是 /cache/xxx.jpg 这类相对路径，必须拼 baseURL + '/images' 才是完整 URL；
 * 直接当 src 用会按前端域名（5173）解析成 404（见 AGENTS.md 坑 35）。
 * <p>没有头像时返回空串：空串在模板的真值判断里也是假，el-avatar 会走默认占位分支，不用再判一次。
 */
function avatarUrl(user) {
    // 用可选链：作者注销或详情精简时可能没有 author 对象，直接取 .avatar 会抛错
    if (user?.avatar) {
        // baseURL 由 main.js 统一设置，换部署域名时只改那一处
        return axios.defaults.baseURL + '/images' + user.avatar
    }
    // 空串表示「没有图」，交给 el-avatar 显示默认头像
    return ''
}

/**
 * 把后端时间格式化成 YYYY-MM-DD HH:mm。
 * <p>故意不引 dayjs：整个详情页只有这一处格式化需求，不值得多一个依赖。
 * <p>后端返回 'yyyy-MM-dd HH:mm:ss'（JDBC 按 Asia/Shanghai 解释）或 ISO 串，Chrome 都能 new Date() 解析；
 * 如果以后换成纯 'yyyy-MM-dd' 的日期字段，会被按 UTC 零点解释，那时要自己拼时区。
 */
function formatTime(time) {
    // 空值（老数据、字段缺失）返回空串，模板插值不会显示 Invalid Date
    if (!time) return ''
    // 交给浏览器解析时间字符串，省掉手写正则拆分
    const d = new Date(time)
    // 年固定 4 位，不需要补零
    const year = d.getFullYear()
    // getMonth() 从 0 开始，所以要 +1；padStart 补两位，避免出现 2025-8-9 这种长短不一的格式
    const month = String(d.getMonth() + 1).padStart(2, '0')
    // 日同理补零，保证同一列时间左对齐看起来整齐
    const day = String(d.getDate()).padStart(2, '0')
    // 小时 24 小时制（getHours 而非 getUTCHours，按浏览器本地时区显示）
    const hour = String(d.getHours()).padStart(2, '0')
    // 分钟补零；秒不显示 —— 帖子/评论精确到分钟足够，也避免同分钟两条看起来一模一样
    const minute = String(d.getMinutes()).padStart(2, '0')
    // 拼成固定格式；用中划线分隔日期、空格分隔时间，和列表页保持一致
    return `${year}-${month}-${day} ${hour}:${minute}`
}

/**
 * 当前登录用户是否就是楼主。
 * <p>匿名帖（表白墙）的后端只对非作者把 uid 置空，作者本人拿到的仍是自己的 uid，
 * 所以这里用 uid 相等判断是安全的，不需要再额外判断匿名（见 AGENTS.md 坑 13）。
 */
function isOwner() {
    // 必须先在 topic 有值时短路：首屏 topic 为 null，直接取 .uid 会抛异常把渲染打断
    return topic.value && store.user.id === topic.value.uid
}

/** 是否是失物招领帖。 */
function isLost() {
    // 按分类 code 判断而不是分类名：名字管理员随时能改，code 建好就不可变（坑 17）
    // 'lost' 是 p2 增量脚本建分类时写死的值，改这里要同步改脚本与 TopicEditor 的预设
    return !!topic.value && topic.value.typeCode === 'lost'
}

/** 失物招领是否已标记「已找回」。 */
function isResolved() {
    // 三层都要判空：extra 只存在于带结构化字段的帖子，普通帖为 null 或缺 status 键
    // 双感叹号把「对象存在但状态不等」统一收敛成布尔，模板里可直接用于三元
    return !!(topic.value && topic.value.extra && topic.value.extra.status === 'resolved')
}

// 详情页的结构化信息：失物招领看物品/地点，校园活动看时间/地点
/**
 * 把 extra JSON 摊平成「标签-值」列表，供模板 v-for 渲染。
 * <p>只保留有值的行：后端允许字段缺省，空行会在卡片里堆出一串「物品：」的空白。
 * <p>数组顺序就是详情页的展示顺序，调整顺序只改这个字面量即可。
 * <p>字段名必须是 EXTRA_KEYS 白名单里的键（见 TopicPostServiceImpl），否则保存时会被后端丢掉。
 */
const extraRows = computed(() => {
    // 先取 extra：普通帖子没有这个字段，取不到就直接返回空数组，模板 v-if 便不渲染整块
    const data = topic.value && topic.value.extra
    if (!data) return []
    // 两种分类的字段集不同：失物招领关心物品/地点/时间/联系方式，校园活动关心起止时间/地点/主办方
    const rows = isLost()
        ? [['物品', data.item], ['地点', data.place], ['时间', data.happenedAt], ['联系方式', data.contact]]
        : topic.value.typeCode === 'activity'
            ? [['开始时间', data.startAt], ['结束时间', data.endAt], ['活动地点', data.place], ['主办方', data.organizer]]
            : []
    // 过滤掉未填写的值，再转成 {label,value} 对象：v-for 的 :key 用 label，比用索引稳定
    return rows.filter(([, value]) => value).map(([label, value]) => ({label, value}))
})

/**
 * 切换失物招领的「已找回」状态。
 * <p>入口只对楼主显示（模板包在 isOwner 分支里），后端还会再校验一次作者身份，前端判断不是权限边界。
 * <p>成功后必须 loadDetail() 重新拉：状态存在 extra JSON 里，本地改不动；
 * 后端同时会清 topic:preview 缓存，列表上的「已找回」标签才会跟着变（见坑 14）。
 */
function toggleStatus() {
    // 取反即目标状态：'resolved' 与 'open' 是后端 /status 接口允许的全集，不要传第三个值
    const next = isResolved() ? 'open' : 'resolved'
    apiForumStatus(topic.value.id, next, () => {
        // 提示文案跟随目标状态：撤销时要说清「撤销了什么」，否则用户以为操作失败
        ElMessage.success(next === 'resolved' ? '已标记为已找回' : '已撤销「已找回」')
        // 重新拉详情：extra.status、元信息行的「已找回」标签都由服务端返回
        loadDetail()
    }, message => {
        // 被禁言、不是作者、帖子已锁定时后端 400 并给中文原因，原样透出
        ElMessage.warning(message)
    })
}

/**
 * 正文渲染：兼容两代存储格式。
 * <p>jwt-1.0 时期正文是 Quill Delta JSON（以 {"ops": 开头），直接当 HTML 渲染会显示成一坨 JSON 原文；
 * 新帖子存的是 ContentSanitizer 白名单过滤后的 HTML，原样返回即可。
 * <p>Delta 分支只还原纯文本（换行转 br）与内嵌图片，不还原加粗/颜色等样式：
 * 旧 Delta 里的样式属性没经过白名单，塞进 innerHTML 反而是 XSS 入口，老数据量也极小。
 */
function deltaToHtml(content) {
    // 空正文直接返回，否则后面的 startsWith 会抛「读取 null 的属性」
    if (!content) return ''
    // 只认 {"ops": 前缀：比「先 JSON.parse 试错」便宜，也不会把合法 HTML（如 <p>）误判成 Delta
    if (!content.startsWith('{"ops":')) return content
    try {
        // 旧数据里存在被截断的 JSON，parse 可能抛错，因此整段包在 try 里
        const delta = JSON.parse(content)
        // ops 是片段数组：文本与图片按原顺序混排，逐个映射再 join 才能保住排版
        return delta.ops.map(op => {
            // 文本片段：Delta 用 \n 表示换行，HTML 里必须换成 <br/> 才有效
            if (typeof op.insert === 'string') {
                // g 标志不能省，否则只有第一个换行生效，整段变成一行
                return op.insert.replace(/\n/g, '<br/>')
            }
            // 图片片段：insert 形如 {image: url}；限制最大宽度，防止大图把卡片撑破
            if (op.insert && op.insert.image) {
                return `<img src="${op.insert.image}" style="max-width:100%"/>`
            }
            // 其他嵌入类型（视频、公式等旧编辑器产物）不渲染，直接丢弃
            return ''
        }).join('')
    } catch {
        // 解析失败说明这条数据是坏的：退回原字符串，至少让用户看到内容而不是白屏
        return content
    }
}

// 正文只在这里算一次：模板 v-html 直接用它，避免每次重渲染都重复 JSON.parse
const renderedContent = computed(() => {
    // topic 还是 null 时返回空串：v-html 收到 null 会把 "null" 渲染出来
    return topic.value ? deltaToHtml(topic.value.content) : ''
})

/**
 * 打开编辑抽屉并回填当前内容。
 * <p>只拷编辑需要的五个字段：把整个 topic 传下去会让 TopicEditor 拿到 author 等无关对象，
 * 提交时又原样带回去，容易被后端当成非法字段。
 */
function openEditor() {
    // extra 缺省给 {}：TopicEditor 里按 extra.xxx 取值，undefined 会让受控输入变成非受控
    editData.value = {
        id: topic.value.id,             // 主键：后端按 id 定位帖子，不要用路由里的字符串参数
        // 其余字段一律原样回填、不 trim 不转类型：用户没动过的字段提交时必须与库里一字不差，否则会被当成修改
        title: topic.value.title,       // 标题回填；不改也要原样带回，否则会被当成 null 覆盖掉
        type: topic.value.type,         // 分类 id（数字），编辑器的下拉框按它选中
        content: topic.value.content,   // 正文可能是 Delta JSON 或 HTML，由编辑器自己兼容
        extra: topic.value.extra || {}  // 结构化字段；普通帖为 null，给空对象避免模板取值报错
    }
    // 打开抽屉：TopicEditor 监听 show，打开时按 editTopic 重置表单（清正文要走 clearBody，见坑 34）
    editor.value = true
}

/**
 * 提交编辑（TopicEditor 的 @update 抛出，参数是完整的提交体）。
 * <p>成功后关抽屉、清回填数据、重新拉详情：标题/正文/分类都可能变，
 * 只改本地 state 容易和富文本里的实际内容不一致。
 */
function handleUpdate(data) {
    apiForumUpdate(data, () => {
        // 先提示再关抽屉：抽屉关掉后提示仍在同一位置，用户能确认操作真的成功
        ElMessage.success('修改成功！')
        // 复位编辑态：不清的话下次点「编辑」会带上一次的旧数据，看起来像「上次没保存」
        editor.value = false
        editData.value = null
        // 重新拉详情，顺带刷新 locked/extra/分类标签等可能一起变了 的字段
        loadDetail()
    }, (message) => {
        // 锁定帖、被禁言、非作者都会在这里被拦下，后端文案已说明原因
        ElMessage.warning(message)
    })
}

/**
 * 删除帖子：二次确认后调接口，成功回列表。
 * <p>帖子的评论、点赞、收藏由后端级联清理，前端不需要再发额外请求。
 * <p>不可恢复，所以确认框用 warning 语义、按钮文案写「确定删除」，防误点。
 */
function handleDelete() {
    // 同 deleteComment：取消走 reject，必须挂 catch 吞掉，否则控制台会报未捕获拒绝
    ElMessageBox.confirm('确定要删除这篇帖子吗？删除后无法恢复。', '确认删除', {
        confirmButtonText: '确定删除',
        cancelButtonText: '取消',
        type: 'warning'
    }).then(() => {
        apiForumDelete(topic.value.id, () => {
            // 删除成功不需要再刷新详情：帖子已经不存在，刷新只会触发「帖子不存在」提示
            ElMessage.success('删除成功！')
            // 回帖子广场；用 push 让浏览器后退仍可用（虽然退回去也只会看到兜底文案）
            router.push('/index')
        }, (message) => {
            // 非作者、被禁言时后端 400，原因原样展示
            ElMessage.warning(message)
        })
    }).catch(() => {})
}

/** 返回帖子广场。 */
function goBack() {
    // 统一回 /index：详情页可能从分类页、搜索结果或通知跳进来，路由里没有记录来源；
    // 分类页的筛选/滚动状态由 IndexView 的 keep-alive 保留，回首页也不会丢
    router.push('/index')
}

// 换帖（或首次拿到详情）时重挂观察器：标题 DOM 是同一个节点被复用，旧观察器必须重建
watch(topic, (value) => {
    // 先收起吸顶条：新帖的标题还没做视口判断，沿用上一篇的状态会闪一下旧标题
    showBanner.value = false
    // 等 DOM 更新完再 observe，此时 titleRef 指向的才是新标题节点
    if (value) nextTick(setupBannerObserver)
})

// 进页面：详情、互动状态、评论三个请求互不依赖，并行发出，比串行省两次往返
onMounted(() => {
    // 拉帖子详情（决定整页是否有内容）
    loadDetail()
    // 拉当前用户的点赞/收藏状态与计数
    loadInteraction()
    // 拉第一页顶层评论
    loadComments()
    // 首次挂载 watch 不会触发，这里补一次观察器初始化；此时 topic 还没到，watch 拿到数据后会再挂一次
    nextTick(setupBannerObserver)
})

onBeforeUnmount(() => {
    // 组件销毁必须断开观察器：它持有 DOM 引用，不断开会让节点无法回收（长列表来回切换时会积压）
    bannerObserver?.disconnect()
})
</script>

<template>
    <!-- 整页两栏：左侧作者名片、右侧正文+评论；760px 以下由媒体查询改为单列 -->
    <div class="detail-page">
        <!-- 作者面板：topic 或 author 缺失（作者被注销）时整块不渲染，避免右侧取不到字段而报错 -->
        <aside v-if="topic && topic.author" class="author-panel">
            <light-card>
                <!-- 头像：avatarUrl 负责拼 baseURL + /images，返回空串时 el-avatar 走默认占位 -->
                <div class="author-panel-avatar">
                    <el-avatar :size="72" :src="avatarUrl(topic.author)"/>
                </div>
                <!-- 用户名 + 性别图标：1=女（粉）、0=男（蓝），其他值（未填）两个图标都不渲染 -->
                <div class="author-panel-name">
                    {{ topic.author.username }}
                    <el-icon v-if="topic.author.gender === 1" style="color: hotpink"><Female/></el-icon>
                    <el-icon v-else-if="topic.author.gender === 0" style="color: dodgerblue"><Male/></el-icon>
                </div>
                <!-- 邮箱：后端按 db_account_privacy 过滤，被隐藏的字段是 null，统一显示 HIDDEN_TEXT -->
                <div class="author-panel-email">{{ topic.author.email || HIDDEN_TEXT }}</div>
                <el-divider style="margin: 12px 0"/>
                <!-- 三种联系方式同理：用 || 而不是 ??，空字符串也要显示占位文案 -->
                <div class="author-contact">
                    <span>微信号</span>
                    <span>{{ topic.author.wx || HIDDEN_TEXT }}</span>
                </div>
                <!-- 微信排第一行：三项互不相关，用户可能只公开其中一项，所以每项各自兜底，不能合并成一格 -->
                <div class="author-contact">
                    <span>QQ号</span>
                    <span>{{ topic.author.qq || HIDDEN_TEXT }}</span>
                </div>
                <!-- QQ 与手机号同理：值可能是 null（隐私开关关掉）或空串（从没填过），两种都落到同一句占位文案 -->
                <div class="author-contact">
                    <span>手机号</span>
                    <span>{{ topic.author.phone || HIDDEN_TEXT }}</span>
                </div>
                <el-divider style="margin: 12px 0"/>
                <!-- 个人简介：允许为空，未填时显示「未填写」，不要留白让面板看起来缺一块 -->
                <div class="author-panel-desc">{{ topic.author.desc || '未填写' }}</div>
            </light-card>
        </aside>
        <!-- 主栏：v-loading 在详情请求期间盖一层遮罩，避免用户点到还没有数据的按钮 -->
        <div class="detail-main" v-loading="loading">
            <!-- 吸顶条占位槽：sticky + height:0，banner 出现/消失都不会把正文顶动（见文件头说明） -->
            <div v-if="topic" class="banner-slot">
                <!-- 只做透明度过渡：slide 类动画在滚动过程中容易和 sticky 位置打架 -->
                <transition name="el-fade-in-linear">
                    <!-- 用 v-show 而非 v-if：banner 会随滚动反复出现，display 切换比反复创建/销毁便宜 -->
                    <div v-show="showBanner" class="topic-banner">
                        <el-button :icon="ArrowLeft" size="small" plain round @click="goBack">返回列表</el-button>
                        <div class="topic-banner-main">
                            <!-- 锁定时挂警示标签：进入详情页第一眼就能看出这帖不能评论 -->
                            <el-tag v-if="topic.locked === 1" type="warning" size="small">已锁定</el-tag>
                            <!-- 分类标签走 TopicTag（颜色来自 store.forum.types），不要换成灰色 el-tag -->
                            <topic-tag :type="topic.type"/>
                            <!-- 标题单行省略（CSS ellipsis）：长标题不会把 banner 撑高、把正文挤下去 -->
                            <span class="topic-banner-title">{{ topic.title }}</span>
                        </div>
                    </div>
                </transition>
            </div>
            <!-- 正文区：只有拿到详情才渲染，加载中或不存在的情况由下面的 v-else-if 兜住 -->
            <div v-if="topic" style="display: flex;flex-direction: column;gap: 10px">
                <!-- 返回条：整行可点，命中区域比只有一个图标大得多 -->
                <div class="back-bar" @click="goBack">
                    <el-icon><ArrowLeft/></el-icon>
                    返回帖子列表
                </div>
                <light-card>
                    <!-- ref 挂在标题上：IntersectionObserver 靠它判断「标题是否已滚出视口」 -->
                    <div ref="titleRef" class="detail-title">{{ topic.title }}</div>
                    <!-- 元信息行：时间 / 置顶 / 锁定 / 分类 / 匿名 / 已找回，全部按需出现，不占位 -->
                    <div class="detail-meta">
                        <!-- 后端 time 已按 Asia/Shanghai 解释，前端只负责格式化 -->
                        <span>{{ formatTime(topic.time) }}</span>
                        <el-divider direction="vertical"/>
                        <!-- top/locked 是 p3 管理端字段，普通帖都是 0；判定用 === 1 避免把 null 当锁定 -->
                        <el-tag v-if="topic.top" type="danger" size="small">置顶</el-tag>
                        <el-tag v-if="topic.locked === 1" type="warning" size="small">已锁定</el-tag>
                        <topic-tag :type="topic.type"/>
                        <!-- 匿名分类（表白墙）标记：提醒读者作者信息不会展示，后端只对非作者隐藏 uid -->
                        <el-tag v-if="topic.typeCode === 'confession'" type="warning" size="small">匿名</el-tag>
                        <el-tag v-if="isLost() && isResolved()" type="success" size="small">已找回</el-tag>
                    </div>
                    <el-divider style="margin: 12px 0"/>
                    <!-- 正文：renderedContent 已把旧 Delta 转成安全 HTML，新数据本身是 sanitize 后的 HTML，故可直接 v-html -->
                    <div class="detail-content" v-html="renderedContent"/>
                    <!-- 结构化字段（失物招领 / 校园活动）：extraRows 为空时整块不渲染，普通帖看不到这个盒子 -->
                    <div v-if="extraRows.length" class="extra-box">
                        <!-- 一行一次 v-for：label 与 value 都已经由 extraRows 算好，模板里不再做字段名映射 -->
                        <div v-for="row in extraRows" :key="row.label" class="extra-row">
                            <span class="extra-label">{{ row.label }}</span>
                            <span class="extra-value">{{ row.value }}</span>
                        </div>
                    </div>
                    <el-divider style="margin: 16px 0"/>
                    <!-- 互动区：两个按钮共用 interactionLoading，任一请求未回来时都会一起转圈 -->
                    <div class="detail-actions">
                        <el-button :type="interaction.liked ? 'primary' : 'default'" :icon="Star" :loading="interactionLoading" @click="toggleInteraction('like')" plain>
                            {{ interaction.liked ? '已点赞' : '点赞' }} {{ interaction.likeCount }}
                        </el-button>
                        <!-- 点赞与收藏都是幂等切换：同一个按钮点两次回到初始态，所以后端只留一个 toggle 接口 -->
                        <el-button :type="interaction.collected ? 'warning' : 'default'" :icon="CollectionTag" :loading="interactionLoading" @click="toggleInteraction('collect')" plain>
                            {{ interaction.collected ? '已收藏' : '收藏' }} {{ interaction.collectCount }}
                        </el-button>
                    </div>
                    <!-- 作者操作区：非楼主整块不渲染（后端也会校验，前端隐藏只为不给出无用的按钮）；含「标记已找回（仅失物招领）」「编辑（锁定帖隐藏）」「删除」 -->
                    <div v-if="isOwner()" class="detail-actions owner-actions">
                        <el-button v-if="isLost()" :type="isResolved() ? 'success' : 'warning'"
                                   @click="toggleStatus" plain size="small">
                            {{ isResolved() ? '已找回（点击撤销）' : '标记为已找回' }}
                        </el-button>
                        <!-- 锁定帖不给编辑入口（后端同样拦）：锁定是管理员的处置，作者改内容会让处置失去意义 -->
                        <el-button v-if="topic.locked !== 1" type="primary" :icon="Edit" @click="openEditor" plain size="small">
                            编辑
                        </el-button>
                        <!-- 删除不受 locked 限制：锁定的帖子作者仍可删，后端对 /delete 只校验作者身份 -->
                        <el-button type="danger" :icon="Delete" @click="handleDelete" plain size="small">
                            删除
                        </el-button>
                    </div>
                </light-card>

                <light-card>
                    <!-- 标题里的数字是 commentTotal（含所有回复），分页 total 用的是 commentRootTotal，两者不要混 -->
                    <div class="comment-section-title">
                        <el-icon><ChatDotSquare/></el-icon>
                        评论 ({{ commentTotal }})
                    </div>
                    <el-divider style="margin: 10px 0"/>

                    <!-- 评论入口：先判锁定 —— 锁定时换成纯提示条，视觉上也不给「可点」的假象 -->
                    <div v-if="topic.locked !== 1" class="comment-entry" @click="openCommentEditor()">
                        <el-icon><EditPen/></el-icon>
                        <span>写下你的评论...（支持加粗、列表、链接和图片）</span>
                    </div>
                    <div v-else class="locked-hint">该帖子已被管理员锁定，暂时不能评论</div>

                    <!-- 评论列表：v-loading 遮住翻页/刷新时的空白，min-height 让遮罩在空列表时也有高度 -->
                    <div v-loading="commentLoading" style="min-height:60px">
                        <div v-if="comments.length === 0 && !commentLoading" class="comment-empty">
                            暂无评论，来发表第一条吧
                        </div>
                        <div v-else class="comment-list">
                            <!-- 递归组件：depth=1 是顶层评论，子回复由 CommentItem 自己往下渲染（视觉最多 3 层） -->
                            <comment-item v-for="comment in comments"
                                          :key="comment.id"
                                          :comment="comment"
                                          :depth="1"
                                          :topic="topic"
                                          :locked="topic.locked === 1"
                                          @reply="openCommentEditor"
                                          @delete="deleteComment"/>
                            <!-- 只传 depth=1：再往下的层级由 CommentItem 自己递归渲染，父组件不关心子树有多深 -->
                        </div>
                    </div>
                    <!-- 只有多页才渲染分页器；total 必须传顶层评论数，传 allTotal 会让页数翻好几倍 -->
                    <div v-if="commentPages > 1" class="comment-pagination">
                        <!-- 分页器只切顶层评论：子回复跟着父评论一起返回，翻页不会把一棵回复树切成两半 -->
                        <el-pagination v-model:current-page="commentPage"
                                       :page-size="COMMENT_PAGE_SIZE"
                                       :total="commentRootTotal"
                                       layout="prev, pager, next"
                                       background
                                       @current-change="changeCommentPage"/>
                        <!-- 只监听 current-change：上一页、下一页按钮与页码点击最终都归到这一个事件 -->
                    </div>
                </light-card>
            </div>
            <div v-else-if="!loading" style="text-align:center;color:grey;padding:40px 0">
                <!-- 兜底文案：正常失败流程里 loadDetail 已 toast 并跳回 /index，能看到这行多是被直接访问的坏链接 -->
                帖子不存在或已被删除
            </div>
        </div>
        <!-- 评论抽屉：顶层评论与回复共用，quote 为 null 表示顶层；关闭由 @close 改 show -->
        <comment-editor
            :show="commentEditor.show"
            :tid="topic ? topic.id : null"
            :quote="commentEditor.quote"
            @close="commentEditor.show = false"
            @submitted="onCommentSubmitted"
        />
        <!-- 编辑抽屉：editTopic 有值即编辑态；关闭时连 editData 一起清，否则下次打开还留着上次的帖子 -->
        <topic-editor
            :show="editor"
            :edit-topic="editData"
            @close="editor=false; editData=null"
            @update="handleUpdate"
            @submit="() => {}"
        />
        <!-- 编辑态只接 @update：TopicEditor 的「发布」在这里不成立（帖子已存在），用空函数占位而不接逻辑 -->
    </div>
</template>

<style lang="less" scoped>
/* 返回条：整行可点，hover 变主题色给出可点反馈 */
.back-bar {
    display: flex;
    align-items: center;
    gap: 4px;
    color: grey;
    font-size: 14px;
    /* 只换色、不加背景和圆角：返回条不是按钮，hover 出底色会和卡片里的 el-button 混成同一层级 */
    cursor: pointer;
    padding: 4px 0;

    &:hover {
        color: var(--el-color-primary);
    }
}

/* 帖子标题：1.4 行高是长中文标题的可读下限，再小两行会挤在一起 */
.detail-title {
    font-size: 22px;
    font-weight: 700;
    line-height: 1.4;
    color: var(--el-text-color-primary);
}

/* 两栏布局：左 220px 固定、右自适应，最大宽 960px 居中，避免超宽屏上正文被拉成一条 */
.detail-page {
    display: flex;
    align-items: flex-start;
    gap: 20px;
    /* 栏宽由两栏各自声明，这里只管两栏关系与整体居中；想改左栏宽度不用动这一段 */
    margin: 20px auto;
    max-width: 960px;
    padding: 0 16px;
}

/* min-width: 0 是关键：flex 子项默认 min-width:auto，右栏里超长标题/代码块会把两栏撑破 */
.detail-main {
    flex: 1;
    min-width: 0;
}

/* 标题滚出视口后出现：slot 高度为 0 + sticky，避免出现/消失时把正文顶动 */
.banner-slot {
    position: sticky;
    top: 0;
    z-index: 30;
    height: 0;
}

/* 吸顶条本体：白底 + 下边框 + 阴影，和正文卡片区分层次；z-index 由父槽位提供 */
.topic-banner {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 8px 12px;
    box-sizing: border-box;
    /* 白底、细下边框、浅阴影是「与正文分层」的三件套：去掉边框只留阴影，两层会糊在一起 */
    background: var(--el-bg-color);
    border-bottom: 1px solid var(--el-border-color-lighter);
    border-radius: 0 0 12px 12px;
    box-shadow: 0 4px 16px rgba(0, 0, 0, .08);
}

/* flex:1 + min-width:0 + 居中：标题过长时走省略号，而不是把左侧返回按钮挤走 */
.topic-banner-main {
    flex: 1;
    min-width: 0;
    /* 内层再开一层 flex 让「标题 + 标签」整体居中；标题仍是这一段里唯一会被压缩的元素 */
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8px;
}

/* 单行省略三件套：nowrap 才有溢出，overflow+ellipsis 才出省略号，缺一个都失效 */
.topic-banner-title {
    font-size: 14px;
    font-weight: 600;
    /* 三件套缺一不可：只留 overflow 会硬切，只留 ellipsis 而没有 nowrap 则根本不会溢出 */
    color: var(--el-text-color-primary);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
}

/* 窄屏把吸顶标题降到 13px：760px 以下按钮已占掉大半宽度，14px 会把标题压到只剩省略号 */
@media (max-width: 760px) {
    .topic-banner-title {
        font-size: 13px;
    }
}

/* 作者面板：sticky 跟随滚动常驻，top:20px 与页面 margin 对齐，避免贴边 */
.author-panel {
    width: 220px;
    flex: none;
    position: sticky;
    top: 20px;
}

/* 头像居中：el-avatar 是行内元素，靠 flex 居中比 text-align 稳 */
.author-panel-avatar {
    display: flex;
    justify-content: center;
    margin-bottom: 10px;
}

/* 用户名与性别图标的横排容器：图标贴名字右侧，间距 5px 够了 */
.author-panel-name {
    display: flex;
    align-items: center;
    justify-content: center;
    /* 居中而不是左对齐：作者面板整体竖排居中，名字这一行歪出去整块就散了 */
    gap: 5px;
    font-size: 18px;
    font-weight: 700;
    color: var(--el-text-color-primary);
}

/* 邮箱：word-break: break-all 防止超长邮箱把 220px 的面板撑出横向滚动 */
.author-panel-email {
    margin-top: 4px;
    /* 12px 比用户名小两档：邮箱是补充信息，视觉上必须让位给 18px 的用户名 */
    font-size: 12px;
    color: var(--el-text-color-secondary);
    text-align: center;
    word-break: break-all;
}

/* 联系方式一行：标签左、值右，space-between 撑开，比固定两列宽度更耐长文本 */
.author-contact {
    display: flex;
    justify-content: space-between;
    gap: 8px;
    /* 上下 3px 是三行联系方式之间的呼吸感：用内边距而不是 margin，行数变化时总高不会跟着翻倍 */
    padding: 3px 0;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 值这一侧：单独提亮一档色阶拉开与标签的层次，右对齐 + 断词防溢出 */
.author-contact span:last-child {
    color: var(--el-text-color-regular);
    text-align: right;
    word-break: break-all;
}

/* 简介：行高 1.6 保证多行可读，同样允许任意位置断词 */
.author-panel-desc {
    font-size: 13px;
    line-height: 1.6;
    color: var(--el-text-color-regular);
    word-break: break-all;
}

/* 窄屏：两栏改单列，作者面板取消 sticky（否则会盖住正文上半屏），宽度拉满 */
@media (max-width: 760px) {
    .detail-page {
        /* 只改方向：gap 20px 沿用上一层的声明，单列后自然变成行间距，不必重写 */
        flex-direction: column;
    }
    /* 窄屏收单列后作者面板改成通栏，宽屏那份 position: sticky 必须一起清掉，否则面板会跟着内容一起滞留 */

    .author-panel {
        width: 100%;
        position: static;
    }
}

/* 元信息行：时间与各种标签横排；不换行折行由 flex 自动处理，gap 8px 统一间距 */
.detail-meta {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-top: 12px;
    /* 固定 grey 而不取主题变量：这一行只是附注，浅色和暗色下都该比正文低调一档 */
    font-size: 13px;
    color: grey;
}

/* 正文容器：字号 15 / 行高 1.8，中文长文最舒服的一组值；下面对 v-html 内容用 :deep 补样式 */
.detail-content {
    font-size: 15px;
    line-height: 1.8;
    color: var(--el-text-color-regular);

    /* v-html 注入的节点拿不到 scoped 属性，必须 :deep 才能命中；限制图片最大宽度防撑破卡片 */
    :deep(img) {
        max-width: 100%;
        border-radius: 4px;
    }

    /* 段落上下 8px：富文本生成的 <p> 默认 margin 太大，会把正文拉得很散 */
    :deep(p) {
        margin: 8px 0;
    }

    /* 引用块：左侧竖线 + 缩进，颜色压灰，和正文区分但不抢眼 */
    :deep(blockquote) {
        border-left: 4px solid var(--el-border-color);
        padding-left: 12px;
        color: grey;
        margin: 12px 0;
    }

    /* 代码块：浅底 + 横向滚动，长行不折行（折行会破坏缩进语义） */
    :deep(pre) {
        background-color: var(--el-fill-color-light);
        border-radius: 4px;
        /* padding 与 overflow 必须成对给：没有内边距时，横向滚动条会紧贴代码文字 */
        padding: 12px;
        overflow-x: auto;
    }
}

/* 互动与作者操作区共用：右对齐，让按钮贴着卡片右下角 */
.detail-actions {
    display: flex;
    gap: 8px;
    justify-content: flex-end;
}

/* 锁定提示条：warning 色系的浅底 + 同色文字，比纯文字更能让用户注意到「不能评论」 */
.locked-hint {
    margin-bottom: 16px;
    padding: 10px 12px;
    border-radius: 6px;
    /* 13px 比正文小一档：提示条是附注，字号跟正文一样大时会被当成正经内容读 */
    font-size: 13px;
    color: var(--el-color-warning);
    background: var(--el-color-warning-light-9);
}

/* 结构化字段盒子：浅灰底把「补充信息」和正文分开，纵向排列每行一组 */
.extra-box {
    margin-top: 16px;
    padding: 12px 14px;
    border-radius: 6px;
    /* 圆角与 .locked-hint 同档：两块都是「附加信息盒」，圆角不一致会像来自两个不同的设计 */
    background: var(--el-fill-color-lighter);
    display: flex;
    flex-direction: column;
    gap: 8px;
}

/* 单个字段行：标签与值横排，长值由 .extra-value 的断词兜住 */
.extra-row {
    display: flex;
    gap: 12px;
    font-size: 14px;
}

/* 标签列固定 72px：让「物品/地点/联系方式」这些不同长度的标签左对齐成一列 */
.extra-label {
    flex: none;
    width: 72px;
    color: var(--el-text-color-secondary);
}

/* 值用正文主色，和灰色标签形成对比；break-all 允许在任意字符处折行 */
.extra-value {
    color: var(--el-text-color-primary);
    word-break: break-all;
}

/* 评论区的区块标题：图标 + 文字横排，字重加大与正文区分 */
.comment-section-title {
    display: flex;
    align-items: center;
    gap: 6px;
    font-weight: 600;
    /* 15px 夹在帖子标题与正文之间：它是区块标题，但抢到和帖子标题一样大就没了主次 */
    font-size: 15px;
}

/* 评论入口：虚线框表示「这是个待填写的槽位」，hover 变主题色提示可点 */
.comment-entry {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 16px;
    padding: 10px 12px;
    /* 虚线用 --el-border-color 而不是 lighter：lighter 太淡，浅色底上几乎看不出这是个框 */
    border: 1px dashed var(--el-border-color);
    border-radius: 6px;
    color: var(--el-text-color-secondary);
    font-size: 14px;
    cursor: pointer;
    transition: all .2s;
    /* 过渡写在整块上：hover 要同时改边框色、字色、底色，三处各写一份很容易漏掉其中一个 */

    &:hover {
        border-color: var(--el-color-primary);
        color: var(--el-color-primary);
        background: var(--el-fill-color-lighter);
    }
}

/* 分页器居中：评论列表宽度不定，居中比靠左更稳 */
.comment-pagination {
    display: flex;
    justify-content: center;
    margin-top: 16px;
}

/* 空评论提示：预留 24px 上下内边距，避免空态时卡片突然变矮 */
.comment-empty {
    text-align: center;
    color: grey;
    font-size: 14px;
    padding: 24px 0;
}

/* 评论列表纵向排列；这里不设 gap，靠每条评论自己的分隔线与内边距控制节奏 */
.comment-list {
    display: flex;
    flex-direction: column;
}

/* 单条评论：下边框当分隔线，最后一条去掉，否则卡片底部会多一道悬空的线 */
.comment-item {
    padding: 12px 0;
    /* 只加下边框、不加下外边距：若再加 margin，相邻两条之间会变成两道留白而不是一条分隔线 */
    border-bottom: 1px solid var(--el-border-color-lighter);

    &:last-child {
        border-bottom: none;
    }
}

/* 头像与正文横排的公共布局：CommentItem 内部也用同名类，这里命中其根节点保持外观一致 */
.comment-body, .reply-item {
    display: flex;
    gap: 10px;
}

/* flex-shrink:0 —— 头像不能被长评论挤扁，宽度由 el-avatar 的 size 决定 */
.comment-avatar {
    flex-shrink: 0;
}

/* 正文列自适应；min-width:0 同样为了让长文本能正常折行而不撑破父容器 */
.comment-main {
    flex: 1;
    min-width: 0;
}

/* 作者名 + 时间横排，gap 8px 与元信息行保持一致 */
.comment-header {
    display: flex;
    align-items: center;
    gap: 8px;
}

/* 评论作者名：比正文略小但加粗，形成「标题-内容」的层次 */
.comment-author {
    font-size: 13px;
    font-weight: 600;
    color: var(--el-text-color-primary);
}

/* 评论时间：灰色小字，弱化到不影响阅读正文 */
.comment-time {
    font-size: 12px;
    color: grey;
}

/* 评论正文：行高 1.6 兼顾多行可读与楼层密度；break-all 处理超长 URL */
.comment-text {
    font-size: 14px;
    /* 1.6 是长评论的可读下限：再大，一屏能看到的楼层数会明显变少 */
    line-height: 1.6;
    color: var(--el-text-color-regular);
    margin: 4px 0;
    word-break: break-all;
}

/* 回复/删除等操作横排，间距 12px 避免误点相邻操作 */
.comment-actions {
    display: flex;
    gap: 12px;
    margin-top: 2px;
}

/* 操作按钮：做成文字链接样式（灰小字），hover 变主题色；删除类用 danger 色区分危险操作 */
.comment-action-btn {
    font-size: 12px;
    color: grey;
    /* 全靠字号和颜色弱化：不加边框和背景，因为一行里会并排「回复 / 删除」两三个入口 */
    cursor: pointer;

    &:hover {
        color: var(--el-color-primary);
    }

    /* 危险操作单独配色：&.danger 是同一个元素同时带 danger 类，交集选择器提高优先级压过上面的 hover */
    &.danger:hover {
        color: var(--el-color-danger);
    }
}

/* 子回复区：缩进 42px ≈ 头像宽度 + 间距，和父评论正文左边缘对齐；浅底把整棵子树圈在一起 */
.comment-replies {
    margin-top: 8px;
    margin-left: 42px;
    /* 内边距把内容从浅底里托起来：换成外边距的话，留白会落在底色外面，灰色盒子会缩成一条 */
    padding: 8px 12px;
    background-color: var(--el-fill-color-lighter);
    border-radius: 4px;
}

/* 子树里的单条回复：首尾去掉内边距，让整块的上下留白只由父容器给，避免叠加变大 */
.reply-item {
    padding: 8px 0;
    /* 首尾清边距用 :first-child / :last-child，而不是在本条上写负外边距：负值会和父容器的内边距相互抵消出错 */

    &:first-child {
        padding-top: 0;
    }
    /* 这两个伪类只能命中本层的第一个/最后一个子元素，跨层级的首个与末个由父容器的内边距兜住 */

    &:last-child {
        padding-bottom: 0;
    }
}

/* 旧版「直接内联回复框」的样式残留：当前回复统一走 CommentEditor 抽屉，这块不再出现在模板里，保留以免影响别处复用 */
.reply-input-area {
    margin-top: 8px;

    /* 内联回复框的按钮行：右对齐，与详情页其他操作区保持同一视觉习惯 */
    .reply-input-action {
        display: flex;
        justify-content: flex-end;
        /* 提交类按钮一律靠右，与页面其它操作区一致：用户不用在每个输入框上重新找按钮在哪 */
        gap: 8px;
        margin-top: 6px;
    }
}
</style>
