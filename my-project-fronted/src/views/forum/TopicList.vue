<!--
  帖子列表 —— 帖子广场（/index）与三个分类页（失物招领 / 校园活动 / 表白墙）共用同一个组件。

  - 页面身份全部来自路由：route.meta.title / meta.hint 决定标题与提示语，meta.typeCode 决定发帖预设分类；
    顶部的分类 chips 只改 ?type=id 复用同一个列表，不跳路由。注意「全部」是 id=0 的伪分类（由 IndexView 插进 types）。
  - 列表是无限滚动：底部 sentinel + IntersectionObserver（setupListObserver），没有上一页/下一页按钮；
    listGeneration 是防竞态的世代号 —— 切分类/搜索/发帖后 resetList() 会自增，旧请求回来发现世代变了就直接丢弃，
    否则慢请求会把上一次筛选的结果追加到新列表尾部。
  - 公告卡片不是硬编码：onMounted 时 GET /api/forum/announcement，正文 v-html 渲染（后端已做 sanitize）。
  - 天气卡片右上角「切换城市」：搜索走 /weather/search，选中后存 localStorage.forum:weatherCity，
    下次进来优先按城市 id 取；既没定位也没选过时用 DEFAULT_CITY（北京）。
  - IndexView 对本组件开了 keep-alive，切分类页会保留滚动位置与筛选条件，所以还要处理 onActivated 的刷新。
-->
<script setup>
// 依赖分四组：自研组件 → 图标 → vue/vue-router → 业务接口；分组注释只是为了读代码时能快速定位
import LightCard from "@/components/LightCard.vue";
import {ArrowRightBold, Calendar, ChatDotSquare, CollectionTag, EditPen, Link, Loading, Star} from "@element-plus/icons-vue";
import {computed, reactive, ref, onMounted, onBeforeUnmount, onActivated, nextTick, watch} from 'vue'
import {useRoute, useRouter} from "vue-router";
import Weather from '@/components/Weather.vue'
// 只有 JS 里手动调用的 ElMessage 需要显式引入；模板用的 el-* 组件由自动导入负责，不在这里列
import {ElMessage} from "element-plus";
import {
    // 公告：右侧公告卡片的标题 / 正文 / 更新时间
    apiForumAnnouncement,
    // 城市检索：关键词搜城市，只服务于「切换城市」弹窗
    apiForumCitySearch,
    // 发帖与出口 IP：发帖时由后端记录作者 IP，前端只负责取当前 IP 展示
    apiForumCreate,
    apiForumIp,
    // 列表两兄弟：分页列表 + 置顶列表，resetList() 里总是成对拉取
    apiForumList,
    apiForumTopTopics,
    // 天气两兄弟：按城市 id 查 / 按经纬度查（浏览器定位成功时走后者）
    apiForumWeather,
    apiForumWeatherCity
} from "@/net/api";
// 只为了读 axios.defaults.baseURL 拼图片地址，本文件的请求全部走 @/net/api，没有直接发出去的
import axios from "axios";
import TopicEditor from "@/components/TopicEditor.vue";
import TopicTag from "@/components/TopicTag.vue";
import {useStore} from "@/store";

/**
 * 列表页的运行时状态与请求编排全在这里（script setup 每个组件实例一份，不是全局单例）。
 * <p>阅读顺序：路由对象 → 路由派生值 → 侧栏（日期/公告/天气）→ 列表分页状态 → 分页与无限滚动 → 发帖与天气。
 * <p>关键约定：任何「重新拉第一页」的入口都必须走 resetList()，因为只有它会把 listGeneration 自增；
 * 漏掉这一步，上一个筛选条件的慢请求返回时会把旧数据拼到新列表尾部（表现为搜索后列表莫名其妙多出几条）。
 * <p>注意 keep-alive：IndexView 缓存了本组件，所以离开再回来不会重跑 onMounted，只能靠 onActivated 补加载。
 */
// 三个路由对象：router 负责跳转（详情/收藏/切分类），route 负责读 meta 与 query，store 提供分类字典
const router = useRouter()
const route = useRoute()
const store = useStore()

// 帖子广场顶部的分类筛选：只用 ?type=id，和侧边栏的分类路由互不影响
// query 里的值一定是字符串，Number 之后空串/undefined 都归一到 0，模板里的 active 判断才不用兼容多种空值
const selectedType = computed(() => Number(route.query.type) || 0)

/**
 * 点击顶部「全部 / 某分类」chip：只把分类 id 写进 ?type=，不跳新路由。
 * <p>这样列表组件实例不重建，keep-alive 缓存的滚动位置与已加载数据都还在；
 * 路由 query 变化后由下方的 watch 统一触发 resetList() 重新拉第一页。
 * @param {number} id 分类 id，0 表示「全部」（伪分类，不代表任何真实 db_topic_type 记录）
 */
function selectType(id) {
    // 浅拷贝现有 query，保留 keyword 等其它筛选条件，只改 type 这一项
    const query = {...route.query}
    // 有 id 就写成字符串：query 的值统一按字符串处理，避免和 route.query 读出来的类型不一致
    if (id) {
        query.type = String(id)
    } else {
        // id 为 0 的「全部」：删掉参数而不是写 type=0，URL 更干净，buildListParams 里的判空也不会带上它
        delete query.type
    }
    // 用 push 而不是 replace：用户可以用浏览器后退回到上一次筛选，符合列表页的直觉
    router.push({path: '/index', query})
}

// 花园的三个分类页复用这个组件，标题与筛选项来自路由 meta
// 分类 code（lost / activity / confession）；帖子广场没有 typeCode，走空串分支
const typeCode = computed(() => route.meta.typeCode || '')
// 页面标题：分类页取 meta.title，帖子广场回落到「帖子广场」
const pageTitle = computed(() => route.meta.title || '帖子广场')
// 标题下的灰色提示语，只有分类页配了 meta.hint，帖子广场为空串（模板里 v-if 不渲染）
const pageHint = computed(() => route.meta.hint || '')

/**
 * 侧栏「当前日期」，输出形如「2026年11月24日」。
 * <p>手工拼接而不用 toLocaleDateString：后者在不同浏览器/系统语言下的中文格式不一致（有的还带星期），
 * 截图进论文时会出现样式差异。此处纯展示，不参与任何业务判断。
 * <p>已知边界：这个 computed 不依赖任何响应式数据，只在首次渲染求值一次并永久缓存，
 * 页面挂着跨过零点不会自动变成第二天（展示用，可接受；要实时得改成定时器驱动的 ref）。
 */
const today = computed(() => {
    // 取一次当前时间，后续都从这一个 Date 实例上读，避免跨零点时年月日互相不一致
    const date = new Date()
    // 年直接取；月要 +1（getMonth 从 0 开始），月和日都补零，避免「11月5日」和「11月15日」宽度跳动
    const year = date.getFullYear()
    const month = String(date.getMonth() + 1).padStart(2, '0')
    const day = String(date.getDate()).padStart(2, '0')
    // 拼成最终中文字符串，模板里不再做任何格式化
    return `${year}年${month}月${day}日`
})

// 天气卡片的数据载体：整体交给 Weather 组件展示，字段名与后端 WeatherVO 一一对应
const weather = reactive({
    // 城市信息（id / name / adm2），成功后用于写 localStorage 缓存
    location: {},
    // 实时天气（温度、天气现象、图标等），字段全部透传给 Weather 组件
    now: {},
    // 未来若干小时预报，交给 Weather 组件自己画折线
    hourly: [],
    // 是否已成功拿到数据；只有为 true 才渲染内容区
    success: false,
    // 是否处于失败态；为 true 时 Weather 组件显示重试按钮
    failed: false,
    // 失败原因文案，用来区分「超时」与「后端没启动」两种场景
    error: ''
})

// 论坛公告：内容由后台「论坛公告」区域维护，取不到时显示占位文案
// 用 reactive 而不是 ref：模板里要分别读 title/content/updateTime，且是三处独立赋值的
const announcement = reactive({
    // 兜底标题：后端返回空标题时仍然显示「论坛公告」而不是一片空白
    title: '论坛公告',
    // 后端 sanitize 过的 HTML 片段；空串时模板显示「暂无公告」占位提示
    content: '',
    // 最后更新时间（后端 LocalDateTime 序列化后的字符串），老库没有该列时是 null
    updateTime: null
})

/**
 * 把公告更新时间格式化成「2026年11月24日更新」。
 * <p>空值或解析失败都返回空串，模板用 v-if 直接隐藏这一行，不显示「Invalid Date」。
 */
const announcementTime = computed(() => {
    // 后端可能从不返回该字段（老库没有 update_time），直接短路
    if (!announcement.updateTime) return ''
    // 兼容后端返回的 "2026-11-24T10:00:00" 与带空格的 MySQL datetime 两种格式
    const date = new Date(announcement.updateTime)
    // 解析失败时 getTime() 是 NaN，此时宁可不显示也不要显示「NaN年NaN月」
    if (Number.isNaN(date.getTime())) return ''
    // 只精确到日：公告不是高频内容，显示时分没有意义
    return `${date.getFullYear()}年${date.getMonth() + 1}月${date.getDate()}日更新`
})

/**
 * 拉取论坛公告（单行配置表 db_forum_announcement，id 固定 1）。
 * <p>失败时静默忽略：公告只是侧栏装饰，不能因为它 401/500 就打断整个列表页的加载。
 */
function loadAnnouncement() {
    // api 层回调式封装：第一个回调是成功，第二个是业务失败（后端 code != 200）
    apiForumAnnouncement(data => {
        // data 为 null 说明后端没有配置公告，保留 reactive 里的默认占位文案
        if (!data) return
        // 逐字段赋值而不是整体替换：reactive 对象被整体替换会丢掉模板已建立的引用
        announcement.title = data.title || '论坛公告'
        announcement.content = data.content || ''
        announcement.updateTime = data.updateTime || null
    }, () => {})
}

// 浏览器定位不可用时的默认城市；可以改成学校所在城市
const DEFAULT_CITY = {id: '101010100', name: '北京'}
// 上次成功解析或手动选择的城市：下次直接按 id 取，不再依赖浏览器定位
const CITY_CACHE_KEY = 'forum:weatherCity'
// 「切换城市」弹窗开关
const cityDialog = ref(false)
// 城市搜索框的关键词（用户输入，未 trim）
const cityKeyword = ref('')
// 城市搜索结果列表，元素形如 {id, name, adm1, adm2}
const cityResults = ref([])
// 搜索请求进行中，用于按钮 loading 并防止回车连发
const citySearching = ref(false)
// 是否已经搜过一次：用来区分「还没搜」和「搜过但没结果」两种空态
const citySearched = ref(false)

// 侧栏展示的客户端出口 IP，初值先占位，避免渲染出空白
const ipAddress = ref('正在获取...')
// 发帖抽屉的显示开关（TopicEditor 的 show）
const editor = ref(false)
// 当前已加载的帖子列表（无限滚动会不断往后追加）
const topics = ref([])
// 置顶帖列表，最多 10 条，仅在帖子广场（无 typeCode）显示
const topTopics = ref([])
// 首屏/重置加载中，绑在列表容器的 v-loading 上
const loading = ref(false)
// 追加下一页加载中，底部 footer 显示「正在加载...」
const loadingMore = ref(false)
// 是否还有下一页；后端返回 hasNext=false 或空页时置 false，无限滚动到此为止
const hasMore = ref(true)
// 加载失败的提示文案，非空时底部显示「重试」按钮并暂停自动加载（防止死循环重试）
const loadError = ref('')
// 下一次要请求的页码：每次成功后按后端回传的 page + 1 递增，不信任本地 +1
const page = ref(1)
// 后端返回的总条数，只在「没有更多了 · 共 x 篇」里展示
const total = ref(0)
// 每页条数，与后端 ForumController 的默认 size 保持一致；改这里要同步考虑缓存 key
const pageSize = 10
// 当前关键词（从 route.query 回填，仅用于拼请求参数，页面上不再单独渲染）
const keyword = ref('')
// 当前分类 id（字符串，来自 route.query.type），空串表示不按分类过滤
const type = ref('')
// 无限滚动的哨兵元素引用：一个 1px 高的空 div，进入视口就触发加载
const listSentinel = ref(null)

// IntersectionObserver 实例，onBeforeUnmount 里必须 disconnect，否则组件销毁后回调仍可能触发
let listObserver = null
// 每次筛选/重置都递增，用来丢弃旧的异步响应，避免搜索时把旧列表拼回来
let listGeneration = 0

/**
 * 按当前路由状态拼装列表请求参数。
 * <p>每次都从 route.query 重新读，而不是用 ref 里可能过期的值，保证「地址栏变了 → 请求参数就变了」。
 * @param {number} targetPage 要请求的页码，从 1 开始
 * @returns {URLSearchParams} 已编码好的查询参数，可直接作为 axios params
 */
function buildListParams(targetPage) {
    // 关键词与分类都回填到 ref，模板/调试时能看出本次请求用的是哪套条件
    keyword.value = route.query.keyword || ''
    type.value = route.query.type || ''
    // 页码与每页条数必然带上；用 String 包一层，URLSearchParams 只接受字符串值
    const params = new URLSearchParams({page: String(targetPage), size: String(pageSize)})
    // 关键词去掉首尾空格再判空：只输入空格不应触发搜索
    if (keyword.value.trim()) params.set('keyword', keyword.value.trim())
    // 分类 id 为空串（「全部」）时不传，后端就会走不过滤的分支
    if (type.value) params.set('type', type.value)
    // 分类页用 code 过滤（lost/activity/confession），与上面的数字 type 二选一，后端按 code 解析
    if (typeCode.value) params.set('typeCode', typeCode.value)
    // 参数顺序即最终 URL 顺序，便于在浏览器 Network 面板里直读
    return params
}

/**
 * 把帖子列表滚回顶部。
 * <p>真正的滚动容器不是 window，而是 IndexView 里 el-scrollbar 的 .el-scrollbar__wrap，
 * 所以要按类名取 DOM；取不到（比如换布局）时静默跳过，不能因为滚动失败就中断列表刷新。
 */
function scrollListToTop() {
    // 用 querySelector 直接找滚动容器：这里拿不到组件 ref，只能按约定类名定位
    const wrap = document.querySelector('.main-content-page .el-scrollbar__wrap')
    // 元素存在才设置，避免 null 上取属性抛异常
    if (wrap) wrap.scrollTop = 0
}

/**
 * 统一的分页加载：
 * - reset=true：清空列表，从第一页重新拉（筛选、搜索、发帖后）
 * - reset=false：把下一页追加到列表尾部（无限滚动）
 */
function loadPage(targetPage, reset = false) {
    // 追加模式的三道闸：正在加载 / 没有更多 / 上次失败（失败要用户点重试，不能自动重试打爆后端）
    if (!reset && (loading.value || loadingMore.value || !hasMore.value || loadError.value)) return

    // 重置模式：先把状态清零并自增世代号，让所有在途请求作废
    if (reset) {
        // 世代号自增是这里最关键的一步，旧请求的回调据此判断自己是否已过期
        listGeneration++
        loading.value = true
        // 重置时把追加态关掉，否则底部会同时显示「正在加载」和首屏 loading
        loadingMore.value = false
        // 清掉上次的错误，否则 loadError 非空会让底部一直显示「重试」而不是新数据
        loadError.value = ''
        hasMore.value = true
        // 页码回到 1；失败时也保持 1，重试才能拉到正确的第一页
        page.value = 1
        // 先清空再请求：让用户立刻看到列表被清掉，而不是等响应回来才闪一下
        topics.value = []
    } else {
        // 追加模式只标记 loadingMore，不动 topics（保留已加载内容）
        loadingMore.value = true
    }

    // 把本次请求的世代号固定下来，回调里比对的是「发请求那一刻」的值
    const generation = listGeneration
    // 走 api 层封装：成功/业务失败两个回调，网络层异常由 api 内部统一 toast
    apiForumList(buildListParams(targetPage), (data) => {
        // 世代已变（用户中途切了分类/搜索/发了新帖）：本次响应作废，否则会污染新列表
        if (generation !== listGeneration) return
        // items 兜底成空数组，后端异常时不会因 undefined 抛错
        const items = data.items || []
        // 重置模式直接覆盖；追加模式走下面的去重合并
        if (reset) {
            topics.value = items
        } else {
            // 翻页期间可能有新帖插入导致边界重复，用 id 集合去重后再追加
            const existing = new Set(topics.value.map(t => t.id))
            // 用 push(...) 一次性追加，减少多次触发响应式更新
            topics.value.push(...items.filter(t => !existing.has(t.id)))
        }
        // 总条数只用于「共 x 篇」文案，转 Number 防止后端返回字符串
        total.value = Number(data.total || 0)
        // 后端异常返回空页但 hasNext=true 时也要停下，避免无限请求
        hasMore.value = Boolean(data.hasNext) && items.length > 0
        // 下一页以服务端回传的 page 为准（防止中途有人删帖导致偏移），回退到本次请求页码
        page.value = Number(data.page || targetPage) + 1
        // 两个 loading 一起关，任何一个漏关都会让底部一直转圈
        loading.value = false
        loadingMore.value = false
        // 等 DOM 更新完再量哨兵位置，否则量到的是追加前的布局
        nextTick(() => {
            // 首屏内容不够高时 sentinel 可能一直可见，继续补下一页直到撑满或没有更多
            if (hasMore.value) maybeLoadMore()
        })
    }, (message) => {
        // 同样先比世代：过期请求的失败不该改变当前页面的错误态
        if (generation !== listGeneration) return
        loading.value = false
        loadingMore.value = false
        // 记下错误文案：非空会让后续的自动追加全部短路，必须用户点「重试」
        loadError.value = message || '加载失败'
        // 同时弹一条 toast，避免用户只看到底部一行小字而以为页面卡了
        ElMessage.warning(message)
    })
}

/**
 * 判断是否需要再加载一页：哨兵在视口下方 300px 内（或已经进入视口）就触发。
 * <p>用 getBoundingClientRect 手算而不是只依赖 IntersectionObserver，是为了兼容
 * 「首屏内容不足一屏」和「keep-alive 回来时哨兵本来就可见」这两种不会触发 observer 回调的场景。
 */
function maybeLoadMore() {
    // 任一闸门关闭就返回：与 loadPage 的追加模式判断保持一致，避免无意义计算
    if (!hasMore.value || loading.value || loadingMore.value || loadError.value) return
    // 哨兵还没挂载（或已被卸载）时直接放弃
    const el = listSentinel.value
    if (!el) return
    // 读取相对视口的位置；这个调用会触发布局，所以放在所有早退判断之后
    const rect = el.getBoundingClientRect()
    // 提前 300px 触发，滚动到底前就开始加载
    // rect.bottom >= 0 排除「哨兵已滚出视口上方」的情况，否则往回滚时会误触发加载
    if (rect.top <= window.innerHeight + 300 && rect.bottom >= 0) {
        // 追加下一页；reset=false 保证不清空已有列表
        loadPage(page.value, false)
    }
}

/**
 * 「重试」按钮：先清掉错误态再重新请求当前页。
 * <p>必须先清 loadError，否则 loadPage 里的追加判断会把自己挡回去，点了没反应。
 */
function retryLoadMore() {
    // 清错误态，解除 loadPage 的短路条件
    loadError.value = ''
    // 页码没有被递增过（失败的请求不改 page），所以这里重试的就是失败的那一页
    loadPage(page.value, false)
}

/**
 * 重置列表：滚回顶部 + 从第一页重新拉。
 * <p>筛选、搜索、发帖成功、路由变化都统一走这里，是「世代号自增」的唯一入口。
 */
function resetList() {
    // 先滚回顶部：新条件的第一页应该从顶部开始看，否则用户会停在旧列表的位置
    scrollListToTop()
    // reset=true 会自增 listGeneration 并清空 topics
    loadPage(1, true)
}

/**
 * 注册无限滚动的 IntersectionObserver（在 nextTick 里调用，确保哨兵已渲染）。
 * <p>优先用 observer（滚动时不跑 JS），但 maybeLoadMore 里仍有手算兜底，
 * 因为 observer 只在「相交状态变化」时回调，哨兵一直可见时不会再触发。
 */
function setupListObserver() {
    // 哨兵没渲染（例如列表为空但 footer 还没出来）或环境不支持 observer 时直接跳过
    if (!listSentinel.value || typeof IntersectionObserver === 'undefined') return
    // 先断开旧的：keep-alive 回来后哨兵是同一个 DOM，重复 observe 会累计回调导致重复请求
    listObserver?.disconnect()
    // entries[0] 是哨兵；isIntersecting 为 true 才需要判断是否补数据
    listObserver = new IntersectionObserver((entries) => {
        if (entries[0]?.isIntersecting) maybeLoadMore()
    }, {rootMargin: '300px 0px'})
    // rootMargin 上下各扩 300px：等价于「距底部还有 300px 就开始加载」，比手算更平滑
    listObserver.observe(listSentinel.value)
}

/**
 * 发帖：提交成功后关抽屉并重置列表，让新帖立刻出现在第一页。
 * <p>失败时只 toast 不关抽屉，用户写的正文还在，可以改完再发（别在这里清 editor.value）。
 * @param {object} data TopicEditor 抛出的表单数据（标题/正文 HTML/分类/extra）
 */
function handleSubmit(data) {
    // 成功：提示 + 关抽屉 + 回到第一页展示新帖
    apiForumCreate(data, () => {
        ElMessage.success('发帖成功！')
        editor.value = false
        // 必须 resetList：新帖排在时间倒序最前，不重置的话用户看不到自己刚发的内容
        resetList()
    }, (message) => {
        // 业务失败（内容为空、10 秒内重复发帖、被禁言等）：后端已给中文原因，直接展示
        ElMessage.warning(message)
    })
}

/**
 * 把库里存的图片地址补全成可直接访问的 URL。
 *
 * 两种形态都要兼容：
 *  - 头像存在 db_account.avatar，是相对路径，如 /avatar/xxx → 需补 /images 前缀
 *  - 正文里插入的图片是编辑器上传后拼好的绝对地址，如 http://localhost:8080/images/cache/xxx
 *
 * 前缀规则与项目既有约定保持一致（见 store/index.js 的 avatarUrl 与 TopicDetail 的 avatarUrl）。
 */
function imageUrl(path) {
    // 空值返回空串：模板里 el-avatar 会退化成显示用户名首字，el-image 不会发出空 src 请求
    if (!path) return ''
    // 已经是 http(s) 绝对地址（编辑器上传后拼好的）原样返回，重复拼接会 404
    if (/^https?:\/\//i.test(path)) return path
    // baseURL 由 main.js 按 VITE_API_BASE_URL 注入，未配置时是 http://localhost:8080，可能为空串
    const base = axios.defaults.baseURL || ''
    // 已经带了 /images 的不重复叠加，避免出现 /images/images/xxx
    return path.startsWith('/images/') ? base + path : base + '/images' + path
}

/**
 * 进入帖子详情页。
 * <p>用 push 保留返回栈，详情页的「返回列表」才能退回当前筛选条件。
 * @param {number} id 帖子 id
 */
function goDetail(id) {
    // 详情路由是 /index/topic/:id，挂在 IndexView 下，所以左侧菜单仍然保留
    router.push(`/index/topic/${id}`)
}

/**
 * 列表卡片上的相对时间：1 小时内按分钟、1 天内按小时、2 天内显示「昨天」，更早只显示「月-日」。
 * <p>不显示年份是为了列表紧凑（跨年的帖子会看不出来，详情页有完整时间）。
 * @param {string} time 后端返回的时间字符串（ISO 或 MySQL datetime）
 * @returns {string} 可直接渲染的相对时间文案，空值返回空串
 */
function formatTime(time) {
    // 没时间（理论上不会，但后端字段可空）就不显示，避免出现「Invalid Date」
    if (!time) return ''
    // new Date 兼容 "2026-11-24T10:00:00" 与 "2026-11-24 10:00:00"（现代浏览器都能解析）
    const d = new Date(time)
    // 差值可能为负（服务器时间快于本地），下面的分支会落到「分钟前」显示 0 分钟前，可接受
    const now = new Date()
    const diff = now - d
    // 60_000 毫秒内：分钟数向下取整，0 分钟前也照实显示
    if (diff < 3600000) return Math.floor(diff / 60000) + ' 分钟前'
    // 1 天内：按小时，避免「23 小时前」这种反直觉的分钟数
    if (diff < 86400000) return Math.floor(diff / 3600000) + ' 小时前'
    // 1~2 天：统一显示「昨天」，比「37 小时前」更好读；这里是写死的 2 天，不再按自然日判断
    if (diff < 172800000) return '昨天'
    // 更早的只给月-日，补零保证对齐；跨年的帖子看不出年份（有意的取舍）
    const mm = String(d.getMonth() + 1).padStart(2, '0')
    const dd = String(d.getDate()).padStart(2, '0')
    return `${mm}-${dd}`
}

// 首屏：拉第一页 + 拉置顶帖 + 挂载无限滚动 observer
onMounted(() => {
    // reset=true 走完整重置流程，保证从别的页面 keep-alive 回来时状态是干净的
    loadPage(1, true)
    // 置顶帖只在帖子广场用，失败时 topTopics 保持空数组，模板 v-if 直接不渲染整块
    apiForumTopTopics(data => topTopics.value = data || [])
    // 等列表 DOM 渲染出来再注册 observer，否则 listSentinel.value 还是 null
    nextTick(setupListObserver)
})

// keep-alive 回来时如果底部 sentinel 仍然可见，补一次加载
onActivated(() => {
    // 缓存恢复后不会重跑 onMounted；若上次正好停在列表底部，这里负责把下一页补上
    nextTick(maybeLoadMore)
})

// 组件真正销毁（非 keep-alive 缓存）时才断开 observer，避免回调持有已卸载组件
onBeforeUnmount(() => {
    // 可选链兜底：observer 可能从未创建成功（首屏就没有哨兵）
    listObserver?.disconnect()
})

// 关键词、分类、分类页 code、路径任一变化都要重新拉第一页：这是筛选与跳分类唯一的触发点
watch(() => [route.query.keyword, route.query.type, route.meta.typeCode, route.path], () => {
    // 用 resetList 而不是 loadPage：必须自增世代号丢弃在途请求，并在列表被替换前滚回顶部
    resetList()
})

// 侧栏友情链接的静态配置：外链图片 + 点击地址（写死在前端，属于展示素材而非业务数据）
const friendLinks = [
    {src: "https://www.itbaima.cn/image/welcome/outsource/image-2.webp", url: "https://www.itbaima.cn/zh-CN"},
    {src: "https://www.itbaima.cn/image/welcome/outsource/image-1.webp", url: "https://www.itbaima.cn/zh-CN"},
    {src: "https://www.itbaima.cn/image/welcome/outsource/image-3.webp", url: "https://www.itbaima.cn/zh-CN"}
];

/**
 * 新标签页打开友情链接。
 * <p>必须带 '_blank'：直接 location.href 会把用户带出论坛，回来还要重新登录态恢复。
 * @param {string} url 目标地址
 */
const openLink = (url) => {
    // 第三个参数省略（noopener 由浏览器默认行为保证），这里只是最简用法
    window.open(url, '_blank');
};

/**
 * 读 localStorage 里上次选择的城市。
 * @returns {object|null} 形如 {id,name,adm2} 的城市；没存过或解析失败返回 null
 */
function readSavedCity() {
    try {
        // 先按字符串取出再 JSON.parse；没有值时给 'null' 让 parse 返回 null 而不是抛错
        const saved = JSON.parse(localStorage.getItem(CITY_CACHE_KEY) || 'null')
        // 必须有 id 才算有效缓存：旧版本可能存过只带 name 的结构，那种无法按 id 查天气
        if (saved && saved.id) return saved
    } catch (e) {
        // 隐私模式下 localStorage 不可用，忽略即可
    }
    // 没有缓存或格式不对：交给调用方走定位或默认城市
    return null
}

/**
 * 记住本次使用的城市，下次进页面直接按 id 取天气。
 * <p>只存 id/name/adm2 三个字段：天气预报数据不缓存（后端 Redis 已缓存 1 小时），
 * 存多了会和后端返回结构耦合，后端改字段这里就得跟着改。
 * @param {object} city 后端返回的 location 对象或城市检索结果项
 */
function saveCity(city) {
    // 城市必须有 id，否则存进去也用不了（下次读出来仍然会被 readSavedCity 过滤掉）
    if (!city || !city.id) return
    try {
        // 手工挑字段序列化，避免把整个天气响应塞进 localStorage 撑爆配额
        localStorage.setItem(CITY_CACHE_KEY, JSON.stringify({
            id: city.id,
            name: city.name || '',
            adm2: city.adm2 || ''
        }))
    } catch (e) {
        // 写入失败不影响本次展示
    }
}

/**
 * 天气请求成功回调：把后端数据整体合进 weather 并翻成成功态。
 * <p>用 Object.assign 而不是逐字段赋值：WeatherVO 字段较多（location/now/hourly），
 * 逐字段写容易漏；整体替换又会让模板引用失效，合并是两者的折中。
 * @param {object} data 后端 WeatherVO
 */
function applyWeather(data) {
    // 空响应直接忽略，保持上一次的状态不变（避免把已有内容清成空白）
    if (!data) return
    // 合并字段：后端新增字段也能自动透传给 Weather 组件
    Object.assign(weather, data)
    // 成功态与失败态互斥，模板靠这两个布尔决定渲染内容还是重试按钮
    weather.success = true
    weather.failed = false
    weather.error = ''
    // 记住这次解析出的城市：下次直接按 id 取，不再被浏览器定位带到别的城市
    if (data.location && data.location.id) saveCity(data.location)
}

/**
 * 天气业务失败（后端返回 code != 200，例如天气 key 未配置）。
 * @param {string|object} message 后端 message，可能是字符串也可能是对象
 */
function weatherFailed(message) {
    // 失败态：清 success、置 failed，Weather 组件据此显示重试入口
    weather.success = false
    weather.failed = true
    // 兼容两种 message 形态，都取不到时给一句兜底文案，避免显示 undefined
    weather.error = typeof message === 'string' ? message : (message && message.message) || '天气信息加载失败'
}

/**
 * 天气网络层异常（axios 抛错，走不到业务回调）。
 * <p>这里把「后端没重启」和「网络超时」分开提示：这两种情况在开发期极常见，
 * 用同一句「加载失败」会让人白排查半天（404 基本就是后端还没更新到有 /weather/city 的版本）。
 * @param {object} error axios 错误对象
 */
function weatherRequestError(error) {
    // 逐层取状态码，任一层为 undefined 都不抛错
    const status = error && error.response && error.response.status
    // 404：接口不存在 = 正在跑的后端是旧包（缺 /weather/city 接口）
    if (status === 404) {
        weatherFailed('后端还没有城市天气接口，请重启后端后再试')
        return
    }
    // 超时判定：axios 自己抛 ECONNABORTED，某些代理/环境只在 message 里带 timeout
    const timeout = error && (error.code === 'ECONNABORTED' || (error.message || '').includes('timeout'))
    // 超时给「请重试」，其它网络错误给「确认后端已启动」
    weatherFailed(timeout ? '天气请求超时，请重试' : '无法连接天气服务，请确认后端已启动')
}

/**
 * 按和风城市 id 取天气（手动切换城市、读缓存城市都走这里）。
 * @param {string} id 和风天气城市 id，如 '101010100'
 */
function requestWeatherByCity(id) {
    // 四个回调依次是：成功 / 业务失败 / 网络异常，全部交回上面三个处理函数统一收口
    apiForumWeatherCity(id,
        applyWeather, weatherFailed, weatherRequestError)
}

/**
 * 按经纬度取天气（浏览器定位成功后走这里）。
 * @param {number} longitude 经度
 * @param {number} latitude 纬度
 */
function requestWeatherByCoords(longitude, latitude) {
    // 参数顺序与后端 /weather?longitude=&latitude= 一致，api 层内部已拼好 params
    apiForumWeather(longitude, latitude,
        applyWeather, weatherFailed, weatherRequestError)
}

/**
 * 回退到默认城市（北京），并在需要时提示用户为什么没显示本地天气。
 * @param {string} message 可选提示语；定位失败是常态，所以给用户一句说明而不是当成错误
 */
function useDefaultCity(message) {
    // 有提示才弹，避免成功路径上多余弹窗
    if (message) ElMessage.warning(message)
    // 按 id 走标准城市请求，与手动选城市是同一条链路，方便排查
    requestWeatherByCity(DEFAULT_CITY.id)
}

/**
 * 天气加载主流程：缓存城市 > 浏览器定位 > 默认城市（逐级降级）。
 * <p>顺序不能反：浏览器定位在国内 Chrome 上经常直接失败（定位服务不可用），
 * 如果先定位，用户每次进来都要等 8 秒超时才看到天气，体验比直接用上次城市差得多。
 */
function locateAndLoadWeather() {
    // 先清掉上一次的失败态，让 Weather 组件回到「加载中」而不是继续显示重试按钮
    weather.failed = false
    weather.error = ''
    // 第一优先级：上次成功解析或手动选择的城市
    const saved = readSavedCity()
    if (saved) {
        // 有缓存就直接按 id 取，全程不碰定位 API，速度最快也最稳定
        requestWeatherByCity(saved.id)
        return
    }
    // 第二优先级：浏览器定位；环境完全没有 geolocation 时直接降级
    if (!navigator.geolocation) {
        useDefaultCity('浏览器不支持定位，已显示默认城市天气，可点「切换城市」')
        return
    }
    // 定位成功回调：拿到坐标后还要校验一次，非法坐标直接降级
    navigator.geolocation.getCurrentPosition(position => {
        // 解构出经纬度，后续只用到这两个值
        const {longitude, latitude} = position.coords
        // 有些环境会给出 0,0 或非法值，这种坐标查不到城市，直接回退
        // 0,0 是几内亚湾海面，和风会返回空数据，所以必须显式排除
        if (!Number.isFinite(longitude) || !Number.isFinite(latitude)
            || (longitude === 0 && latitude === 0)) {
            useDefaultCity('定位结果不可用，已显示默认城市天气，可点「切换城市」')
            return
        }
        // 坐标合法：走后端反查城市再取天气
        requestWeatherByCoords(longitude, latitude)
    }, () => {
        // Chrome 的定位服务在国内经常不可用，定位失败是常态，不再当成错误
        useDefaultCity('定位不可用，已显示默认城市天气，可点「切换城市」手动选择')
    }, {
        // 8 秒还没结果就放弃：再久用户已经觉得页面卡住了
        timeout: 8000,
        // 关掉高精度：城市级天气不需要 GPS 级精度，省电也避免触发权限弹窗的强提示
        enableHighAccuracy: false,
        // 允许复用 10 分钟内的定位结果，减少重复定位
        maximumAge: 600000
    })
}

/**
 * 天气卡片「重试」按钮的回调（由 Weather 组件的 retry 事件触发）。
 * <p>重试等于完整重跑一遍降级链：可能上次是定位失败，这次缓存/默认城市就能成。
 */
function retryWeather() {
    // 直接复用主流程，避免维护两套逻辑
    locateAndLoadWeather()
}

/**
 * 打开「切换城市」弹窗。
 * <p>每次打开都清空上次的关键词与结果：否则用户会看到上一次的搜索结果，
 * 以为弹窗没刷新（citySearched 也要复位，否则会立刻显示「没有找到匹配的城市」）。
 */
function openCityPicker() {
    // 打开弹窗
    cityDialog.value = true
    // 清空输入框
    cityKeyword.value = ''
    // 清空结果列表
    cityResults.value = []
    // 复位「已搜索」标记，让空态文案回到初始状态
    citySearched.value = false
}

/**
 * 按关键词检索城市（支持中文与拼音，后端走和风 geoapi）。
 * <p>三个回调都要复位 citySearching，否则一次失败后按钮会永久卡在 loading。
 */
function searchCity() {
    // 去掉首尾空格；空串不发请求，避免打一堆无意义的接口
    const keyword = cityKeyword.value.trim()
    // 空关键词或已有请求在飞就忽略（回车键容易连发）
    if (!keyword || citySearching.value) return
    // 进入 loading：按钮转圈，同时下面的空态文案要暂时隐藏
    citySearching.value = true
    // 先复位「已搜索」，搜索返回后再置 true，避免过程中闪一下「没有找到匹配的城市」
    citySearched.value = false
    // 成功回调：把结果规整成数组（后端理论上返回数组，异常时兜底空数组）
    apiForumCitySearch(keyword, data => {
        cityResults.value = Array.isArray(data) ? data : []
        citySearching.value = false
        citySearched.value = true
    }, message => {
        // 业务失败（关键词不合法、天气 key 未配置等）：同样结束 loading 并标记已搜索
        citySearching.value = false
        citySearched.value = true
        ElMessage.warning(message)
    }, () => {
        // 网络层异常：提示重启后端（该接口是后加的，旧包会 404）
        citySearching.value = false
        citySearched.value = true
        ElMessage.error('城市检索失败，请确认后端已重启')
    })
}

/**
 * 选中某个城市：写缓存 + 关弹窗 + 提示 + 立即按该城市取天气。
 * @param {object} city 城市检索结果项，至少含 id 与 name
 */
function chooseCity(city) {
    // 先写缓存：即使后面的天气请求失败，下次进来也还是这个城市（不会又跑回定位）
    saveCity(city)
    // 关掉弹窗，回到侧栏继续看天气
    cityDialog.value = false
    // 给一次明确反馈，用户才知道切换成功（天气内容变化可能不明显）
    ElMessage.success(`已切换到 ${city.name}`)
    // 按 id 重新取天气；注意用 city.id 而不是城市名，和风接口只认 id
    requestWeatherByCity(city.id)
}

// 顶层直接执行（不是 onMounted）：组件缓存后再次激活不需要重新拉天气，只在实例创建时跑一次
// 天气与公告都在 script 顶层发起，让请求与首屏渲染并行，不用等 onMounted 之后才开始
locateAndLoadWeather()
// 公告是侧栏装饰，与列表请求并行拉取，互不阻塞
loadAnnouncement()

// 客户端出口 IP：只做展示（侧栏「当前IP地址」），失败也不影响任何功能，所以三级回调全部降级成文案
apiForumIp(
    success => {
        // 正常返回 {ip: "..."}；若后端结构变了就退化成整个对象的 JSON，至少能看到内容
        ipAddress.value = success.ip || JSON.stringify(success)
    },
    (message, status, url) => {
        // 业务失败：把后端返回、状态码、URL 都打出来，方便排查（429 是限流，401 是没登录）
        console.error(`IP获取失败: ${message} | 状态码: ${status} | URL: ${url}`);
        // 401：未登录时该接口也可能被安全链拦下，给出比「无法获取」更准确的提示
        if (status === 401) {
            ipAddress.value = "需要登录才能获取"
        } else if (status === 429) {
            // 429：命中 RateLimit/FlowLimitingFilter，提示用户稍后再看
            ipAddress.value = "请求过于频繁"
        } else {
            // 其它业务错误统一文案
            ipAddress.value = "无法获取IP地址"
        }
    },
    error => {
        // 网络层异常：先打日志，再把超时和连接失败区分开
        console.error('网络请求失败:', error.message);
        // 超时判定逻辑与天气那边保持一致，避免同一类问题两种提示
        if (error.code === "ECONNABORTED" || error.message.includes("timeout")) {
            // ECONNABORTED 是 axios 超时的固定 code；个别适配器只给 message，所以再兜一层字符串判断
            ipAddress.value = "请求超时"
        } else {
            // 其余错误一律按断网处理：这里不弹 toast，IP 只是侧栏装饰，不值得打断用户
            ipAddress.value = "网络连接异常"
        }
    }
);
</script>

<!-- 模板：整体是「左帖子流 + 右固定侧栏」两栏布局，窄屏时侧栏下沉（见 style 末尾的 @media） -->
<template>
    <!-- 两栏布局：左侧帖子流（flex:1 自适应），右侧 280px 固定侧栏；最大宽 900px 居中，避免大屏拉太宽 -->
    <div style="display: flex;margin: 20px auto;gap: 20px;max-width: 900px">
        <!-- 左栏：标题 + 发帖入口 + 分类 chips + 置顶 + 无限滚动列表 + 底部状态 -->
        <div style="flex: 1">
            <!-- 页面标题区：标题来自 route.meta.title，分类页才有提示语 -->
            <div class="board-header">
                <!-- 标题：帖子广场与三个分类页共用，靠路由 meta 区分 -->
                <div class="board-title">{{ pageTitle }}</div>
                <!-- 提示语只有分类页配置了 meta.hint，帖子广场不渲染这一行 -->
                <div v-if="pageHint" class="board-hint">{{ pageHint }}</div>
            </div>
            <!-- 发帖入口：整块可点，点击只是打开抽屉，真正的提交在 TopicEditor 里 -->
            <light-card>
                <!-- 用 @click 而不是包 button：视觉上是输入框样式的提示条，不是按钮 -->
                <div class="creat-topic" @click="editor=true">
                    <!-- 铅笔图标，暗示可编辑 -->
                    <el-icon>
                        <EditPen/>
                    </el-icon>
                    <!-- 文案随场景变化：分类页带页面名（如「点击发布失物招领...」），广场用通用文案 -->
                    {{ typeCode ? '点击发布' + pageTitle + '...' : '点击发表主题...' }}
                </div>
            </light-card>
            <!-- 分类 chips：只在帖子广场显示（分类页已经固定了 typeCode，再给切换会自相矛盾） -->
            <light-card v-if="!typeCode && store.forum.types.length" class="type-tabs" style="margin-top: 10px">
                <!-- 每个 chip 对应一个分类；「全部」是 id=0 的伪分类，由 IndexView 插在数组最前面 -->
                <div v-for="item in store.forum.types" :key="item.id"
                     class="type-chip"
                     :class="{active: selectedType === item.id}"
                     @click="selectType(item.id)">
                    <!-- 分类色点取自 db_topic_type.color，与 TopicTag 保持同一套配色 -->
                    <span class="type-dot" :style="{background: item.color}"></span>
                    <!-- 分类名 -->
                    {{ item.name }}
                </div>
            </light-card>
            <!-- 置顶帖：只在广场显示，最多 10 条；整行可点直接进详情 -->
            <light-card v-if="!typeCode && topTopics.length" style="margin-top: 10px">
                <!-- 每条置顶一行：红色「置顶」标记 + 标题 + 相对时间 -->
                <div class="top-topic-row" v-for="item in topTopics" :key="item.id" @click="goDetail(item.id)">
                    <!-- 用 el-tag 而不是给整行加红，避免和分类色点抢视觉 -->
                    <el-tag type="danger" size="small">置顶</el-tag>
                    <!-- 标题单行省略号截断，靠 CSS 的 ellipsis 处理超长标题 -->
                    <span class="top-topic-title">{{ item.title }}</span>
                    <!-- 时间也按列表的规则做相对化，保持两处口径一致 -->
                    <span class="top-topic-time">{{ formatTime(item.time) }}</span>
                </div>
            </light-card>
            <!-- 主列表容器：v-loading 只绑首屏 loading，追加加载由底部 footer 自己提示 -->
            <div style="margin: 10px 0;display: flex;flex-direction: column;gap: 10px" v-loading="loading">
                <!-- 空态：加载中不显示，避免「还没有人发帖」和 loading 同时出现 -->
                <div v-if="topics.length === 0 && !loading" style="text-align: center;color: grey;padding: 40px 0">
                    <!-- 分类页的文案带页面名，广场用通用文案，引导用户发第一帖 -->
                    {{ typeCode ? '还没有' + pageTitle + '，来发第一条吧！' : '还没有人发帖，快来发表第一个帖子吧！' }}
                </div>
                <!-- 帖子卡片：整张卡片可点进详情；:key 用帖子 id 保证追加时不复用错位 -->
                <div v-for="topic in topics" :key="topic.id" class="topic-card" @click="goDetail(topic.id)">
                    <!-- 高度 100% 让 light-card 撑满外层 div，避免不同内容高度导致卡片参差 -->
                    <light-card style="height: 100%">
                        <!-- 卡片主体：左文右图，手机端只收窄图不会换行 -->
                        <div class="topic-body">
                            <!-- 左侧文字区：作者行 + 标题 + 摘要 -->
                            <div class="topic-main">
                                <!-- 作者行：头像 + 名字 + 时间；匿名帖的 username 由后端替换成「匿名同学」 -->
                                <div class="topic-author">
                                    <!-- 有头像才渲染 el-avatar；imageUrl 负责补 /images 前缀 -->
                                    <el-avatar v-if="topic.avatar" :size="28" :src="imageUrl(topic.avatar)">
                                        <!-- 头像加载失败/为空时 element-plus 会回退显示这段插槽文字，取用户名首字 -->
                                        {{ topic.username?.charAt(0) }}
                                    </el-avatar>
                                    <!-- 没头像的用户用聊天图标占位，比空白更有信息量 -->
                                    <el-icon v-else><ChatDotSquare/></el-icon>
                                    <!-- 名字与时间竖排 -->
                                    <div class="topic-author-main">
                                        <!-- 作者名；匿名分类下后端已把 uid 置空、名字换成「匿名同学」 -->
                                        <div class="topic-author-name">{{ topic.username }}</div>
                                        <!-- 发布时间，走相对时间格式化 -->
                                        <div class="topic-author-time">{{ formatTime(topic.time) }}</div>
                                    </div>
                                </div>
                                <!-- 标题行：置顶标记与标题同行，标题占满剩余宽度 -->
                                <div class="topic-header">
                                    <!-- 置顶帖在列表里也打标，和顶部置顶区重复但不冲突（用户可能只看列表） -->
                                    <el-tag v-if="topic.top" type="danger" size="small" class="top-tag">置顶</el-tag>
                                    <!-- 标题：CS.S. 这里不截断字数，靠 CSS 行数与省略控制 -->
                                    <div class="topic-title">{{ topic.title }}</div>
                                </div>
                                <!-- 摘要由后端提取为纯文本，所以这里不会出现正文里的图片 -->
                                <div v-if="topic.preview" class="topic-preview">{{ topic.preview }}</div>
                            </div>
                            <!-- 封面同样来自后端：只取正文第一张图，不会把整篇正文的图都加载出来 -->
                            <!-- 没有封面的帖子不渲染这一列，文字区自动占满整行 -->
                            <div v-if="topic.cover" class="topic-cover">
                                <!-- lazy：图片滚进视口才加载，列表滚动时省流量也省内存 -->
                                <el-image :src="imageUrl(topic.cover)" fit="cover" lazy/>
                            </div>
                        </div>
                        <!-- 卡片底部元信息：互动数 + 分类标签 + 状态标签 -->
                        <div class="topic-meta">
                            <!-- 点赞/收藏数用 || 0 兜底，后端可能不返回这两个字段（老缓存） -->
                            <span class="meta-item">赞 {{ topic.likeCount || 0 }} · 藏 {{ topic.collectCount || 0 }}</span>
                            <!-- 分类标签统一用 TopicTag，颜色与顶部 chips 同源，不要换成灰色 el-tag -->
                            <topic-tag :type="topic.type"/>
                            <!-- 失物招领专属：extra.status === 'resolved' 才显示「已找回」，其它分类没有这个字段 -->
                            <el-tag v-if="topic.typeCode === 'lost' && topic.extra && topic.extra.status === 'resolved'"
                                    type="success" size="small">已找回</el-tag>
                            <!-- 锁定态：locked 是 1/0 的数字字段，必须用 === 1 判断（后端可能返回字符串） -->
                            <el-tag v-if="topic.locked === 1" type="warning" size="small">已锁定</el-tag>
                        </div>
                    </light-card>
                </div>
                <!-- 无限滚动哨兵：1px 高的空节点，进入视口 300px 内即触发加载下一页 -->
                <div ref="listSentinel" class="list-sentinel" aria-hidden="true"></div>
            </div>
            <!-- 底部状态栏：有数据或出错时才显示，纯空态已经有上面的空文案了 -->
            <div v-if="topics.length > 0 || loadError" class="list-footer">
                <!-- 正在追加下一页：转圈 + 文案 -->
                <template v-if="loadingMore">
                    <!-- is-loading 是 element-plus 的旋转动画类名 -->
                    <el-icon class="is-loading"><Loading/></el-icon>
                    <!-- 提示用户下面还在加载，不是卡住了 -->
                    <span>正在加载...</span>
                </template>
                <!-- 加载失败：显示后端原因 + 重试按钮；此状态下自动追加已被 loadError 挡住 -->
                <template v-else-if="loadError">
                    <!-- 直接展示后端返回的中文原因 -->
                    <span>{{ loadError }}</span>
                    <!-- link 样式按钮，视觉更轻；点击后清错误态并重拉当前页 -->
                    <el-button link type="primary" @click="retryLoadMore">重试</el-button>
                </template>
                <!-- 没有更多：给出总数，让用户知道列表到底有多少内容 -->
                <template v-else-if="!hasMore">
                    <!-- total 是后端返回的总条数，不是已加载条数 -->
                    <span>没有更多了 · 共 {{ total }} 篇</span>
                </template>
                <!-- 默认分支：还有下一页但用户没滚到哨兵，提供手动加载兜底（键盘操作/observer 失效时可用） -->
                <template v-else>
                    <!-- 传 page.value（下一页页码）且 reset=false，保证是追加而不是重置 -->
                    <el-button link type="primary" @click="loadPage(page, false)">加载更多</el-button>
                </template>
            </div>
        </div>
        <!-- 右栏侧栏：收藏入口 + 公告 + 天气 + 日期/IP + 友情链接，整体 sticky 跟随滚动 -->
        <div style="width: 280px">
            <!-- sticky 定位：整列内容在页面滚动时吸附，避免右侧大片空白 -->
            <div style="position: sticky;top: 20px">
                <!-- 收藏入口卡片：点击跳到「我的收藏」页 -->
                <light-card>
                    <!-- 用 div 承接点击，左右分别是文案和箭头图标 -->
                    <div class="collect-entry" @click="router.push('/index/collects')">
                        <!-- 星形图标 + 文案 -->
                        <span><el-icon><Star/></el-icon> 查看我的收藏</span>
                        <!-- 右箭头暗示「会跳转」，这里由整行点击处理，不单独绑事件 -->
                        <el-icon><ArrowRightBold/></el-icon>
                    </div>
                </light-card>
                <!-- 论坛公告卡片：标题与正文都由管理端维护，正文是 sanitize 后的 HTML -->
                <light-card style="margin-top: 10px">
                    <!-- 卡片头：图标 + 公告标题（后端没配标题时后端也给了默认值） -->
                    <div style="font-weight: bold">
                        <el-icon>
                            <CollectionTag/>
                        </el-icon>
                        <!-- 公告标题动态绑定；空值兜底在 script 的 loadAnnouncement 里做过 -->
                        {{ announcement.title }}
                    </div>
                    <!-- 分割线，视觉上把标题和正文分开 -->
                    <el-divider style="margin: 10px 0"/>
                    <!-- 公告正文：v-html 渲染富文本（后端 ContentSanitizer 已白名单过滤），空时显示占位提示 -->
                    <div class="announcement-body"
                         v-html="announcement.content || '暂无公告，管理员可在后台「论坛公告」中编辑。'"/>
                    <!-- 更新时间只有后端返回有效时间才显示，格式「x年x月x日更新」 -->
                    <div v-if="announcementTime" class="announcement-time">{{ announcementTime }}</div>
                </light-card>
                <!-- 天气卡片：数据由 script 顶层的 locateAndLoadWeather 拉取 -->
                <light-card style="margin-top: 10px">
                    <!-- 卡片头：左边标题，右边「切换城市」入口 -->
                    <div style="display: flex; justify-content: space-between; align-items: center">
                        <!-- 天气标题 -->
                        <div style="font-weight: bold">
                            <el-icon>
                                <Calendar/>
                            </el-icon>
                            天气信息
                        </div>
                        <!-- 打开城市选择弹窗：这是浏览器定位失败时的主要兜底入口 -->
                        <el-button link type="primary" size="small" @click="openCityPicker">切换城市</el-button>
                    </div>
                    <!-- 分割线 -->
                    <el-divider style="margin: 10px 0"/>
                    <!-- Weather 组件自己处理成功/失败两态；:failed 控制是否显示重试，@retry 回到降级主流程 -->
                    <weather :data="weather" :failed="weather.failed" @retry="retryWeather"/>
                </light-card>

                <!-- 城市选择弹窗：append-to-body 避免被侧栏 sticky 容器的层叠上下文裁掉 -->
                <el-dialog v-model="cityDialog" title="选择城市" width="360px" append-to-body>
                    <!-- 搜索框：回车与右侧按钮都能触发；clearable 方便换关键词 -->
                    <el-input v-model="cityKeyword" placeholder="输入城市名，如 郑州" clearable
                              @keyup.enter="searchCity">
                        <!-- 输入框尾部内嵌搜索按钮，loading 绑的是 citySearching（请求中不可重复点） -->
                        <template #append>
                            <el-button :loading="citySearching" @click="searchCity">搜索</el-button>
                        </template>
                    </el-input>
                    <!-- 有结果：逐条渲染，点击即切换 -->
                    <div v-if="cityResults.length" class="city-results">
                        <!-- 每条显示城市名 + 省市区，重名城市（如两个「朝阳」）靠 adm1/adm2 区分 -->
                        <div v-for="city in cityResults" :key="city.id" class="city-item"
                             @click="chooseCity(city)">
                            <!-- 城市名 -->
                            <span class="city-name">{{ city.name }}</span>
                            <!-- 一级/二级行政区，帮用户确认选的是哪个同名城市 -->
                            <span class="city-adm">{{ city.adm1 }} {{ city.adm2 }}</span>
                        </div>
                    </div>
                    <!-- 搜索过且不在 loading 但没结果：给空态文案，否则弹窗里会一片空白 -->
                    <div v-else-if="citySearched && !citySearching" class="city-empty">没有找到匹配的城市</div>
                </el-dialog>
                <!-- 日期与 IP 卡片：两行 info-text，左边标题右边值 -->
                <light-card style="margin-top: 10px">
                    <!-- 当前日期：本地拼接的「x年x月x日」，跨零点不自动刷新（展示用） -->
                    <div class="info-text">
                        <!-- 行标题 -->
                        <div>当前日期</div>
                        <!-- 值：由 today 这个 computed 提供 -->
                        <div>{{ today }}</div>
                    </div>
                    <!-- 当前 IP：由 /api/ip 拉取，未登录/限流/超时都会降级成对应文案 -->
                    <div class="info-text">
                        <!-- 行标题 -->
                        <div>当前IP地址</div>
                        <!-- 值：初始「正在获取...」，失败后变成具体原因 -->
                        <div>{{ ipAddress }}</div>
                    </div>
                </light-card>
                <!-- 友情链接区块标题 -->
                <div style="font-size: 14px;margin-top: 10px;color: grey">
                    <el-icon>
                        <Link/>
                    </el-icon>
                    友情链接
                    <!-- 标题下的分割线 -->
                    <el-divider style="margin:10px 0"/>
                </div>
                <!-- 友情链接两列网格：图片本身就是卡片，整块可点 -->
                <div style="display: grid;grid-template-columns: repeat(2,1fr); grid-gap: 10px;margin-top: 10px">
                    <!-- 按 link.url 做 key：三条链接目前指向同一地址，实际部署时要注意 key 会撞（现网只有 2 条可见） -->
                    <div v-for="link in friendLinks" :key="link.url" class="friend-link" @click="openLink(link.url)">
                        <!-- 图片高度 100% 撑满网格单元，裁切交给父元素的 overflow:hidden -->
                        <el-image :src="link.src" style="height: 100%"/>
                    </div>
                </div>
            </div>
        </div>
        <!-- 发帖抽屉：default-type 传页面 code，让分类页发帖时自动预选对应分类；close/submit 两个事件回传状态 -->
        <topic-editor :show="editor" :default-type="typeCode" @close="editor=false" @submit="handleSubmit"/>
    </div>
</template>

<style lang="less" scoped>
/* 侧栏「标签 : 值」行：两端对齐，让日期/IP 的排版整齐 */
.info-text {
    display: flex;
    justify-content: space-between;
    color: grey;
    font-size: 14px;
}

// 后台维护的公告正文（HTML），限制在卡片内滚动，避免长公告把侧栏撑长
.announcement-body {
    max-height: 260px;
    overflow-y: auto;
    margin: 10px;
    font-size: 14px;
    line-height: 1.75;
    /* 1.75 行高是中文长段落的下限，再小公告读起来会挤；字色用灰，和帖子正文（主色）区分开 */
    color: grey;
    word-break: break-word;

    /* 覆盖 v-html 注入段落的默认外边距：ElMessage 之外的全局样式不会作用到 v-html 内容，必须 :deep */
    :deep(p) {
        margin: 0 0 8px;
    }

    /* 最后一段不留底部外边距，否则卡片底部会多出一截空白 */
    :deep(p:last-child) {
        margin-bottom: 0;
    }

    /* 公告里可能贴大图：限制最大宽度，避免横向溢出把侧栏撑破 */
    :deep(img) {
        max-width: 100%;
        height: auto;
    }

    /* 链接用主题主色，与正文字色（灰）区分，暗示可点击 */
    :deep(a) {
        color: var(--el-color-primary);
    }
}

/* 公告更新时间：小字 + 次要色，弱化处理，不与正文抢注意力 */
.announcement-time {
    margin: 10px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 分类 chips 容器：允许换行，分类多时自动折成两行而不是横向滚动 */
.type-tabs {
    display: flex;
    flex-wrap: wrap;
    gap: 7px;
    padding: 10px 14px;
}

/* 单个分类 chip：inline-flex 让色点与文字基线对齐；padding 刻意做小，避免 chips 区太高 */
.type-chip {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    /* 内边距只给 2/7：chips 条要和搜索栏挤在一屏内，做大就会把第一条帖子顶下去 */
    padding: 2px 7px;
    border: 1px solid transparent;
    border-radius: 3px;
    background: #f5f5f5;
    color: var(--el-text-color-regular);
    /* 固定 20px 行高让有/无色点的 chip 高度一致，横扫切换分类时 chips 条不会跳动 */
    font-size: 14px;
    line-height: 20px;
    /* 边框算进宽度：hover/选中时只改边框颜色不改宽度，chips 行不会因为 1px 抖动而重排 */
    box-sizing: border-box;
    cursor: pointer;
    transition: background-color .3s;
    user-select: none;
}

/* hover 只改背景色，不改边框：选中态才用边框，避免 hover 和 active 看起来一样 */
.type-chip:hover {
    background: #dadada;
}

/* 选中态：用暖色描边（1px 透明边框已预留位置，切换时不产生布局跳动） */
.type-chip.active {
    border-color: #ead4c4;
}

/* 分类色点：圆形小点，颜色由行内 background 覆盖；inset 阴影给浅色分类勾一圈轮廓 */
.type-chip .type-dot {
    width: 10px;
    height: 10px;
    border-radius: 50%;
    /* flex: none 是关键：chips 宽度不够时色点会被压成椭圆，加上它才始终是正圆 */
    flex: none;
    box-shadow: inset 0 0 0 1px rgba(0, 0, 0, .08);
}

/* 暗色模式：浅灰底在深色背景上太刺眼，换成深灰 */
:global(.dark) .type-chip {
    background: #282828;
}

/* 暗色模式 hover：提亮而不是压暗，才符合深色背景的直觉 */
:global(.dark) .type-chip:hover {
    background: #5e5e5e;
}

/* 暗色模式选中描边：降低饱和度，避免在深色底上过于跳 */
:global(.dark) .type-chip.active {
    border-color: #64594b;
}

/* 收藏入口行：两端对齐（文案在左、箭头在右），整行可点 */
.collect-entry {
    display: flex;
    justify-content: space-between;
    align-items: center;
    /* 14px 与侧栏其他行统一；不加下划线，避免和「我的收藏」列表里的帖子链接混淆 */
    font-size: 14px;
    color: var(--el-text-color-regular);
    cursor: pointer;
    transition: opacity .2s;
}

/* hover 用降透明度而不是换色：不影响图标与文字的主次关系 */
.collect-entry:hover {
    opacity: 0.6;
}

/* 置顶列表行：标题自适应撑满，时间固定宽度靠右 */
.top-topic-row {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 4px 0;
    /* 上下只留 4px：置顶最多 10 条，行高再大就会把「全部」列表的第一条挤出首屏 */
    font-size: 14px;
    cursor: pointer;
}

/* hover 变主题色，提示可点击进详情 */
.top-topic-row:hover {
    color: var(--el-color-primary);
}

/* 置顶标题：单行省略，flex:1 让它吃掉除标签和时间之外的全部宽度 */
.top-topic-title {
    flex: 1;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

/* 置顶时间：小字次要色，不参与省略计算 */
.top-topic-time {
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 页面标题区：与下面的卡片留 12px 间距 */
.board-header {
    margin-bottom: 12px;
}

/* 页面标题：20px / 600 字重，是整页视觉层级最高的文字 */
.board-title {
    font-size: 20px;
    font-weight: 600;
    color: var(--el-text-color-primary);
}

/* 分类页提示语：比标题小一号的次要色文字，只做引导 */
.board-hint {
    margin-top: 4px;
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 友情链接缩略图容器：圆角 + 裁切，图片比例不统一时也不会破坏网格 */
.friend-link {
    border-radius: 5px;
    overflow: hidden;
    cursor: pointer;
}

/* 发帖入口：灰色圆角「输入框」外观，高 40px 与真实输入框对齐，让用户误以为可点开写 */
.creat-topic {
    background-color: #efefef;
    border-radius: 5px;
    height: 40px;
    /* 行高也写 40px：单行文字靠 line-height 垂直居中，比 flex 更稳（图标是行内元素，用 flex 会和文字分家） */
    font-size: 14px;
    line-height: 40px;
    padding: 0 10px;
    color: grey;

    /* 只有 hover 时才把光标改成手型：静态手型会让人以为整块是表单控件 */
    &:hover {
        cursor: pointer;
    }
}

/* 暗色模式下把入口底色压深，浅灰在深色底上过亮 */
.dark .creat-topic {
    background-color: #1c1c1c;
}

/* 帖子卡片：hover 轻微上浮 1px 表达可点，位移很小以免列表滚动时抖动 */
.topic-card {
    cursor: pointer;
    transition: transform 0.15s ease;

    /* 只做位移不做阴影：卡片已经有 light-card 的底色，再加阴影会显得脏 */
    &:hover {
        transform: translateY(-1px);
    }
}

/* 作者行：头像与名字横向排列 */
.topic-author {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 8px;
}

/* 名字 + 时间竖排，行高压到 1.3 让两行更紧凑 */
.topic-author-main {
    display: flex;
    flex-direction: column;
    line-height: 1.3;
}

/* 作者名：13px 半粗，比标题弱、比时间强，形成三级层次 */
.topic-author-name {
    font-size: 13px;
    font-weight: 600;
    color: var(--el-text-color-primary);
}

/* 发布时间：12px 次要色 */
.topic-author-time {
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 标题行：置顶标签在左、标题在右，顶部对齐（标签不随标题多行居中） */
.topic-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
}

/* 帖子标题：flex:1 占满剩余宽度，行高 1.5 保证多行标题的可读性 */
.topic-title {
    font-size: 15px;
    font-weight: 600;
    line-height: 1.5;
    flex: 1;
}

/* 卡片主体：左文右图，顶部对齐（图片固定高，不参与拉伸） */
.topic-body {
    display: flex;
    gap: 12px;
    align-items: flex-start;
}

/* 文字区：flex:1 吃掉剩余宽度 */
.topic-main {
    flex: 1;
    /* 必须允许收缩，否则长标题会把右侧缩略图挤出卡片 */
    min-width: 0;
}

/* 右侧封面：固定尺寸 */
.topic-cover {
    flex: none;
    /* 固定尺寸：预留空间可避免图片加载完成后发生布局跳动（CLS） */
    width: 108px;
    height: 76px;
    border-radius: 6px;
    overflow: hidden;
    background: var(--el-fill-color-light);
}

/* el-image 是行内元素，转成 block 并撑满容器，否则底部会多出几像素的基线空隙 */
.topic-cover .el-image {
    display: block;
    width: 100%;
    height: 100%;
}

/* 摘要：两行截断 */
.topic-preview {
    /* 两行截断：摘要长度已由后端限制，这里只做视觉收口 */
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
    margin-top: 6px;
    /* 13px + 1.6 行距：正文是 14px，摘要只小一号、行距几乎不变，卡片下半截才不会显得空 */
    font-size: 13px;
    line-height: 1.6;
    color: var(--el-text-color-regular);
}

/* 置顶标签：不参与 flex 收缩，且与标题留 6px 间距 */
.top-tag {
    flex-shrink: 0;
    margin-right: 6px;
}

/* 卡片底部元信息行：各项之间 16px 间隔，13px 灰色弱化 */
.topic-meta {
    display: flex;
    align-items: center;
    gap: 16px;
    margin-top: 8px;
    /* 和摘要同号（13px）但颜色更浅：层级靠色差拉开而不是字号，元信息才不会抢摘要的注意力 */
    font-size: 13px;
    color: grey;
}

/* 单项元信息（赞/藏）：图标与文字居中对齐 */
.meta-item {
    display: flex;
    align-items: center;
    gap: 4px;
}

/* 哨兵：必须真实占据 1px 高度，display:none 会让 IntersectionObserver 永远不相交 */
.list-sentinel {
    height: 1px;
}

/* 底部状态栏：居中的一行提示，padding 底部小一点，避免与页面留白叠加 */
.list-footer {
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8px;
    /* 上下不对称（16/8）：上边要和最后一张卡片拉开距离，下边紧接哨兵，对称会让页尾凭空多出一屏 */
    padding: 16px 0 8px;
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 状态栏里的 link 按钮跟随 13px，和左右文字同号，不显得突出 */
.list-footer .el-button {
    font-size: 13px;
}

/* 城市结果区：最多 280px 高后内部滚动，避免城市多时弹窗超过一屏 */
.city-results {
    margin-top: 12px;
    max-height: 280px;
    overflow-y: auto;
}

/* 单条城市：左名字右行政区，底部分隔线用最浅的边框色 */
.city-item {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 8px 6px;
    /* 整行都是热区（不只是城市名）：上下 8px 让每行约 34px 高，小屏上用手指点也不容易点错 */
    cursor: pointer;
    border-bottom: 1px solid var(--el-border-color-lighter);
}

/* hover 用填充色表示可点，比改文字色更不容易和选中态混淆 */
.city-item:hover {
    background: var(--el-fill-color-light);
}

/* 城市名：14px 常规字号，是这一行的主要信息 */
.city-name {
    font-size: 14px;
}

/* 行政区：12px 次要色，只作辅助区分 */
.city-adm {
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 搜索无结果的空态：居中、留白，避免看着像加载失败 */
.city-empty {
    margin-top: 16px;
    text-align: center;
    color: var(--el-text-color-secondary);
    font-size: 13px;
}

/* 手机端（≤640px）：封面缩小到 88×64，给标题让出更多宽度，文字不换行太碎 */
@media (max-width: 640px) {
    /* 只缩封面，别在这里动卡片的 padding / 字号：手机上一改就是两套间距，滚动时卡片会忽松忽紧 */
    .topic-cover {
        width: 88px;
        height: 64px;
    }
}
</style>
