<!--
  在线阅读器（/read/:id）—— 独立全屏路由，不套 IndexView 的左侧菜单，路由守卫对 /read* 单独判登录态。

  - 同一份组件按 resource.fileType 分两套渲染：
      PDF  → pdfjs-dist，单页 canvas（renderPage），支持页码跳转、缩放、书签大纲（getOutline，
             没有书签的 PDF —— 比如 Chrome「打印为 PDF」—— 按钮禁用并提示）；
      EPUB → epubjs 的 renderTo（分页、字号缩放、navigation.toc 目录），进度用 locations 的位置数。
  - 书文件流必须走 /api/campus/library/{id}/file（登录校验 + Range 分段），不能走 /images/**；
    这里用 axios 直接拉 arrayBuffer，headers 里手动带 accessHeader()（见 AGENTS.md 坑 26）。
  - 进度保存按 (uid,rid) upsert，翻页后防抖 1 秒（scheduleSave），离开页面时再补一次；
    卸载时要 destroy 掉 rendition / pdf 文档，否则 epubjs 的 iframe 和省内存都留着。
  - 键盘 ←/→ 翻页、全屏切换、窗口 resize 后重绘都在这一个组件里，改动时注意别打断正在进行的 renderTask。
  - 版面是「档案册」风格：类名统一 arc 前缀，配色、字体、间距全部来自 archive.css 里的 arc 变量，
    组件只负责三段式布局（顶栏「返回 / 书名 / 工具」、次栏「章节 + 百分比」、
    主体「目录侧栏 + 阅读区」、底栏「翻页」），换主题不必动这个文件。
  - 状态机只有三态：loading → 渲染成功，或 loading → error。error 一旦置值就整块替换阅读区，
    不提供「重试」按钮，因为线上失败几乎都是文件本身被改坏（管理端 EpubValidator 上传时已拦过一道）。
-->
<script setup>
import {computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import axios from 'axios'
import {ElMessage} from 'element-plus'
// 项目内依赖：accessHeader() 拼的是带登录态的请求头，电子书文件端点要校验身份，缺了直接 401；
// ArchiveCode / ArchiveIcon 是本页唯一的展示原语（编号徽章 + 线稿图标），颜色与线宽都取自 CSS 变量
import {accessHeader} from '@/net'
import ArchiveCode from '@/components/archive/ArchiveCode.vue'
import ArchiveIcon from '@/components/archive/ArchiveIcon.vue'
import {apiCampusLibraryDetail, apiCampusLibraryProgress} from '@/net/api'
// 两套渲染引擎：PDF 交给 pdfjs-dist，EPUB 交给 epubjs。两者都是按需进入本页 chunk 的体积大头，
// 所以阅读器被做成独立顶层路由（/read/:id），不套 IndexView 的侧栏布局，也不拖慢论坛首屏
import * as pdfjsLib from 'pdfjs-dist'
import workerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url'
import ePub from 'epubjs'

// 必须在第一次 getDocument 之前指定 worker 地址：Vite 打包后 pdf.js 无法按相对路径自己找到 worker，
// 不设会退化成主线程解析（大文件直接卡死界面）。?url 让 Vite 把 worker 单独产出一个带哈希的静态文件。
pdfjsLib.GlobalWorkerOptions.workerSrc = workerUrl

// 路由对象：id 从 route.params 取，goBack 用它拼详情页地址
const route = useRoute()
// 路由器：返回详情页用 push 而不是 back()，见 goBack 里的说明
const router = useRouter()

// 首屏骨架屏开关：详情接口回来之前为 true，模板里压住整块阅读区
const loading = ref(true)
// PDF 正在重绘：目前只用于语义标记（模板未直接读），保留是为了将来做「渲染中」遮罩时不用再加状态
const rendering = ref(false)
// 错误文案：非空即进入错误态，模板用 v-if 整块替换阅读区
const error = ref('')
// 资源元信息（title / fileType / fileUrl / progress），详情接口原样存下来给 computed 和保存进度用
const resource = ref(null)
// pdf.js 文档对象：用 shallowRef 而不是 ref，因为该对象内部引用环极多，深层响应式会白跑一遍 Proxy 且拖慢渲染
const pdf = shallowRef(null)
// epubjs 的 Book 实例（整本书 + spine/manifest），同样用 shallowRef 避免被 Vue 代理
const epubBook = shallowRef(null)
// epubjs 的 Rendition（真正挂 iframe、管分页与主题的那层），翻页/缩放/销毁都通过它
const epubRendition = shallowRef(null)
// 当前页码：PDF 是真实页号，EPUB 是 locations 位置序号（都从 1 开始，与后端 progress.page 同义）
const page = ref(1)
// 总页数：PDF 取 numPages，EPUB 取 locations 数量；0 表示未知（加载中或位置生成失败）
const total = ref(0)
// PDF 画布缩放倍数，1 表示「适宽/适高」自适应后的原始大小，范围 0.5~3
const zoom = ref(1)
// EPUB 字号档位，1 对应基准 19px，范围 0.7~1.8；与 zoom 分开是因为两者含义不同（字号 vs 画布）
const fontScale = ref(1)
// 目录（PDF 书签或 EPUB toc）拍平后的数组，元素形如 {title, dest, depth}
const outline = ref([])
// 目录侧栏是否展开：窄屏下它是全屏浮层，跳转/按 Esc 后自动收起
const outlineVisible = ref(false)
// PDF 画布节点引用：renderPage 直接读它拿 2d 上下文与尺寸
const canvasRef = ref(null)
// 阅读区容器引用：拿 clientWidth/Height 算「一页能放多大」，容器变化后要重算
const viewportRef = ref(null)
// EPUB iframe 的挂载点：epubjs 会把 iframe 插进来，所以它必须常驻 DOM（用 v-show 不用 v-if）
const epubViewerRef = ref(null)

// 当前 PDF 渲染任务：pdf.js 同一 canvas 上并发 render 会互相覆盖，必须先 cancel 再开新的
let renderTask = null
// 进度保存的防抖计时器句柄
let saveTimer = null
// resize 的防抖计时器句柄
let resizeTimer = null
// 上一次成功提交（或已排队）的「page/total」快照，用来跳过重复请求
let lastSaved = ''

// 顶栏书名：详情未回来或后端 title 为空时显示「在线阅读」，避免顶栏先闪一段空白
const title = computed(() => resource.value?.title || '在线阅读')
// 是否走 EPUB 渲染：后端只存 pdf / epub 两种，统一转小写比较，防止历史上传存成 EPUB 这种大小写混杂值
const isEpub = computed(() => (resource.value?.fileType || '').toLowerCase() === 'epub')
// 阅读进度百分比：total 为 0（EPUB 位置未生成或加载失败）时返回 0，否则会出现 NaN% 或 Infinity%
const percent = computed(() => total.value ? Math.round(page.value * 100 / total.value) : 0)
// 顶栏比例文字：EPUB 展示字号百分比、PDF 展示画布缩放百分比，两者都换算成整数，避免 100.00000001% 这种显示
const zoomLabel = computed(() => `${Math.round((isEpub.value ? fontScale.value : zoom.value) * 100)}%`)

/* ---- 档案册风格用的展示字段（纯展示，不参与渲染逻辑） ---- */
// 档案编号：把后端主键补零成 5 位（WK-00012），资源未加载时用 0 占位，纯粹是版式装饰
const wkCode = computed(() => 'WK-' + String(resource.value?.id ?? 0).padStart(5, '0'))
// EPUB 当前所在章节的 href：由 relocated 事件写入，chapterLabel 用它反查目录里对应条目的标题
const currentHref = ref('')

/** 顶栏下面那行的左半边：EPUB 显示当前章节名，PDF 显示总页数 */
const chapterLabel = computed(() => {
    // 详情还没回来：返回空串而不是「未命名」，否则首屏会闪一下错误文案
    if (!resource.value) return ''
    // PDF 没有章节概念，退化成「PDF · 共 N 页」；总数未知时用「—」占位，不显示 0 页
    if (!isEpub.value) return `PDF · 共 ${total.value || '—'} 页`
    // 反查当前章节：outline 是文档顺序，reverse 之后 find 拿到的就是「最后一个 ≤ 当前定位」的条目，
    // 也就是说跨章节滚动时显示的是所在章节而不是下一个章节；dest 可能带 #锚点，比较前先切掉
    const hit = currentHref.value
        ? [...outline.value].reverse().find(item => String(item.dest || '').split('#')[0] === currentHref.value)
        : null
    // 命中就显示章节标题；没命中（书里没 toc 或 href 对不上）时给个中性文案，不让这行空着
    return hit?.title || 'EPUB · 分页阅读'
})

/**
 * 首次进入时拉详情，再按 fileType 分派到 PDF / EPUB 初始化。
 * <p>失败分两条路：详情接口本身失败走 apiCampusLibraryDetail 的 failure 回调；
 * 文件加载失败在各自 try/catch 里置 error。两条路都必须把 loading 收尾，否则骨架屏一直转圈。
 */
async function load() {
    // 复位骨架屏与错误：同组件换 id 复用时不会残留上一次的失败提示
    loading.value = true
    // 清空上一本的错误文案，避免新的加载过程中还显示旧的报错
    error.value = ''
    // 详情接口只回元信息（title/fileType/fileUrl/progress），文件本体另外拉，避免一次请求两份大流量
    apiCampusLibraryDetail(route.params.id, async (data) => {
        // 先落资源信息：下面所有 computed（isEpub/title/wkCode）都依赖它，必须先赋值再判断
        resource.value = data
        // 只有外链、没上传站内文件的资源：阅读器无内容可画，直接给一句能看懂的提示并允许返回详情
        if (!data.fileUrl) {
            error.value = '该资源暂未提供站内阅读文件，可返回详情页查看外链'
            // 收起骨架屏，否则提示会盖在 loading 下面
            loading.value = false
            return
        }
        // EPUB 分支整体走另一套渲染，这里提前分派，避免下面 PDF 的代码再包一层 if
        if (isEpub.value) {
            // 交给 loadEpub：它内部自己 try/catch，不会把异常抛回来
            await loadEpub(data)
            return
        }
        // 剩下全按 PDF 处理：解析失败要区分「文件坏了」和「组件卸载」，用 try 收口
        try {
            // 走文件端点而不是 /images/：既要带登录头，又要让 pdf.js 按需 Range 取页（不整本下载）
            const task = pdfjsLib.getDocument({
                // baseURL 为空时拼出相对路径，保证 dev 代理与生产反代两种部署都不用改代码
                url: `${axios.defaults.baseURL || ''}/api/campus/library/${data.id}/file`,
                // 手动塞 Authorization 头：pdf.js 自己发请求，不经过 axios 拦截器
                httpHeaders: accessHeader()
            })
            // 等文档解析完（这一步只加载目录/页对象，正文按页拉取）
            pdf.value = await task.promise
            // 页数来自文档本身，用来算百分比和页码上界
            total.value = pdf.value.numPages
            // 上次读到的页码；老记录可能没有 page 字段，按第 1 页算
            const saved = Number(data.progress?.page || 1)
            // 夹到 [1, numPages]：文件被替换过（页数变少）时，旧进度可能越界，不夹会取到空页
            page.value = Math.min(Math.max(saved, 1), total.value)
            // 书签大纲：没有书签的 PDF（如浏览器打印生成）getOutline 返回 null，这里兜成空数组，
            // 模板里用 outline.length 判断是否禁用目录按钮
            outline.value = await flattenOutline(await pdf.value.getOutline().catch(() => null))
            // 先收骨架屏：canvas 是 v-show 控制的，此时才有真实尺寸可量
            loading.value = false
            // 等一帧让 DOM 更新完（canvas 尺寸依赖 clientWidth/Height）
            await nextTick()
            // 画出当前页
            await renderPage()
        } catch (e) {
            // 解析失败基本是文件损坏或后端没返回 PDF 流，打日志方便对照后端响应
            console.error(e)
            // 给用户一句可行动的提示，不把 pdf.js 的英文异常原样抛出来
            error.value = 'PDF 加载失败，请确认文件是否正常'
            // 收尾骨架屏，否则错误提示会被盖住
            loading.value = false
        }
    }, message => { // 详情接口失败：同样要收起骨架屏，并把后端 message 原样透出
        // 收起骨架屏
        loading.value = false
        // 记录文案，进错误态（文件没上传、资源被删、未登录都会走到这里）
        error.value = message
        // 再弹一次 toast：用户可能已经滚到下面，只看错误块会以为页面卡住了
        ElMessage.warning(message)
    })
}

/**
 * 拉 EPUB 二进制并用 epubjs 渲染。
 * <p>EPUB 不能像 PDF 那样分段加载，必须整本 arrayBuffer 进内存（后端 50MB 上限已挡掉超大文件）；
 * rendition 的 iframe 由 epubjs 自己插进 epubViewerRef，所以父容器必须已经存在于 DOM。
 */
async function loadEpub(data) {
    // 整段包 try：网络失败、书结构损坏、解析异常都归到同一个错误提示，不区分技术细节
    try {
        // 直接用 axios 拉原始字节：EPUB 是 zip，不能让 axios 按 JSON 解析，必须声明 arraybuffer
        const response = await axios.get(
            // 同一个文件端点，后端按 Range 返回；EPUB 体积小，这里一次性拿全
            `${axios.defaults.baseURL || ''}/api/campus/library/${data.id}/file`,
            // 带登录头 + 二进制响应类型；少任何一项都会 401 或得到乱码
            {responseType: 'arraybuffer', headers: accessHeader()}
        )
        // 把字节交给 epubjs；注意它不会校验合法性，坏文件在后面的 ready/display 才报错
        const book = ePub(response.data)
        // 存进 shallowRef，供 onEpubRelocated 里的 locations 查询和卸载时 destroy
        epubBook.value = book
        // 等 book.ready：spine/manifest 解析完才能 renderTo，否则拿到的 section 列表是空的
        await book.ready
        // 等一帧：renderTo 需要一个已有尺寸的挂载点，否则首屏按 0×0 排版
        await nextTick()
        // 创建 rendition（真正负责 iframe 与分页的层）
        const rendition = book.renderTo(epubViewerRef.value, {
            // 宽高都撑满父容器，具体纸页宽度由 CSS 的 max-width 控制
            width: '100%',
            height: '100%',
            // 分页模式：与纸书阅读习惯一致，也是「上一页/下一页」按钮的前提
            flow: 'paginated',
            // 不并排双栏：窄屏下双栏会把字排得过窄，且页数与 progress 的对应关系会变复杂
            spread: 'none',
            // 禁掉书内脚本：第三方/盗版 EPUB 常在正文里塞 script，允许执行等于在 iframe 里跑任意代码
            allowScriptedContent: false
        })
        // 保存引用：翻页、调字号、resize、销毁都要用它
        epubRendition.value = rendition
        // 书页排版：纸色/墨色 + 衬线体，字号基准 19px 由 themes.fontSize 按档位叠加
        rendition.themes.register('archive', {
            // body 是整页基准：颜色/底色/字体/行高/字距/两端对齐/内边距都在这里定，
            // 内边距留给纸张留白，box-sizing 保证 100% 宽不会撑出横向滚动条
            body: {
                // 墨色略偏暖灰，纯黑在米白纸上对比过强
                color: '#2A2E28',
                // 纸色与阅读器背景区分开，形成「纸放在桌面上」的层次
                background: '#FAF8F4',
                // 衬线优先，中文回落到思源宋体/宋体；西文兜 Georgia，最后任意 serif
                'font-family': '"Noto Serif SC", "Source Han Serif SC", "Songti SC", Georgia, serif',
                // 基准字号；zoomBy 会通过 themes.fontSize 覆盖成 19 * fontScale
                'font-size': '19px',
                // 行高 1.72：中文长段落 1.6~1.8 之间最耐读
                'line-height': '1.72',
                // 极小的字距，抵消中文字体默认偏紧的观感
                'letter-spacing': '.1px',
                // 两端对齐：右边缘整齐，接近纸书排版
                'text-align': 'justify',
                // 上下 28、左右 46：左右留白大于上下，是书籍版心比例
                padding: '28px 46px',
                // 内边距算在 100% 内，避免 iframe 里出现横向滚动条
                'box-sizing': 'border-box'
            },
            // 段落：段间距 12px、首行不缩进（中文 EPUB 多数自己带全角空格缩进，再加会变两格）
            p: {margin: '0 0 12px', 'text-indent': '0'},
            // 插图：宽度不超过版心，高度自适应，防止大图撑破页面
            img: {'max-width': '100%', height: 'auto'},
            // 标题：加粗、轻微负字距（中文大字号默认偏散）、上下留白拉开层次
            'h1, h2, h3': {'font-weight': '700', 'letter-spacing': '-.3px', margin: '1.2em 0 .6em'}
        })
        // 应用刚注册的主题（register 只是登记，不 select 不生效）
        rendition.themes.select('archive')
        // 按当前字号档位覆盖基准字号，保证恢复进度后字号与上次一致
        rendition.themes.fontSize(`${Math.round(19 * fontScale.value)}px`)
        // 目录：Gutenberg 等来源的 toc 有时缺失或只有一条 license 条目，所以单独 try，失败不影响正文
        try {
            // loaded.navigation 是异步的，等它解析完再读 toc
            const nav = await book.loaded.navigation
            // 拍平成带 depth 的一维数组，模板好渲染缩进
            outline.value = flattenNav(nav.toc)
        } catch (e) {
            // 目录拿不到就退化成无目录：按钮禁用，但书照常能读
            outline.value = []
        }
        // 位置信息（locations）生成比较耗时，也会因书的结构异常失败，单独兜住
        try {
            // 每 600 字符一个「位置」：一屏正文约 700~800 字，这样每次翻页页码一定会变，
            // 用 1200 时会出现「按了方向键正文动了但页码不动」的错觉（EPUB 没有真实纸书页码）。
            await book.locations.generate(600)
            // 位置总数即「总页数」，用于百分比和页码展示
            total.value = book.locations.length()
        } catch (e) {
            // 生成失败不阻塞阅读：total 置 0 后退化为「不显示总页数、不保存精确页码」
            console.warn('EPUB 位置信息生成失败，进度将按百分比估算', e)
            total.value = 0
        }
        // 上次读到的位置；没有记录时按第 1 页
        const saved = Number(data.progress?.page || 1)
        // 夹到 [1, total]；total 为 0（位置生成失败）时用 max(total, 1) 兜底，避免夹出 0 或负数
        page.value = Math.min(Math.max(saved, 1), Math.max(total.value, 1))
        // 起始 CFI：EPUB 的定位串，null 表示从书首开始
        let startCfi = null
        // 只有位置信息可用且确实不是第 1 页时才换算，否则 display(undefined) 从书首打开
        if (total.value > 1 && page.value > 1) {
            // locations 索引从 0 开始，页码从 1 开始，这里的 -1 不能省
            startCfi = book.locations.cfiFromLocation(page.value - 1)
        }
        // 真正渲染：display 会插 iframe、按容器算分页，是比较重的一步
        await rendition.display(startCfi || undefined)
        // 监听翻页/跳转事件（epubjs 在 iframe 内滚动或调用 next/prev 后都会触发 relocated）
        rendition.on('relocated', onEpubRelocated)
        // iframe 有焦点时 window 的 keydown 收不到，所以要在 rendition 上再挂一份键盘处理
        rendition.on('keydown', (event) => {
            // 左方向键上一页
            if (event.key === 'ArrowLeft') go(-1)
            // 右方向键下一页
            else if (event.key === 'ArrowRight') go(1)
        })
        // 一切就绪才收骨架屏，避免用户先看到半渲染的页面
        loading.value = false
    } catch (e) {
        // 打日志便于判断是网络问题还是书结构问题（后者多与坑 33 的 xhtml 格式有关）
        console.error(e)
        // 面向用户的统一提示；具体原因交给后端上传校验和控制台
        error.value = 'EPUB 加载失败，请确认文件是否正常'
        // 收尾骨架屏
        loading.value = false
    }
}

/**
 * 把 epubjs 的嵌套 toc 拍平成带 depth 的一维数组（模板按 depth 做缩进）。
 * <p>递归时把同一个 result 往下传，保证子项追加在父项后面、保持阅读顺序。
 */
function flattenNav(items, depth = 0, result = []) {
    // toc 可能整个缺失（有些书没有 nav/ncx），直接返回已累积的结果
    if (!items) return result
    // 按文档顺序遍历，父项先 push，子项紧随其后
    for (const item of items) {
        // label 可能是空串或带换行空白：trim 后为空就写「未命名」，避免目录里出现一行看不见的条目
        result.push({title: item.label?.trim() || '未命名', dest: item.href, depth})
        // 有子章节才递归；depth + 1 用来在模板里算左缩进
        if (item.subitems?.length) flattenNav(item.subitems, depth + 1, result)
    }
    // 返回累积结果（顶层调用拿到完整数组）
    return result
}

/**
 * epubjs 每次翻页/跳转后回调。
 * <p>同步 currentHref（给「当前章节名」用）与 page（给页码和进度用），最后排队保存进度。
 * @param {object} location 含 start.href / start.cfi 等定位信息
 */
function onEpubRelocated(location) {
    // 记录当前所在文档的 href，chapterLabel 用它反查目录条目标题
    if (location?.start?.href) currentHref.value = location.start.href
    // 位置换算可能因 locations 还没生成好而抛错，单独 try 不影响「章节名」和「保存进度」
    try {
        // 当前定位的 CFI 串
        const cfi = location?.start?.cfi
        // 三个前提缺一不可：有 CFI、位置总数已知、book 的 locations 已生成
        if (cfi && total.value && epubBook.value?.locations) {
            // 把 CFI 换成 locations 索引
            const index = epubBook.value.locations.locationFromCfi(cfi)
            // 索引可能返回 -1（不在任何位置区间内），只有合法值才更新页码
            if (typeof index === 'number' && index >= 0) {
                // 索引从 0 开始，页码从 1 开始
                page.value = index + 1
            }
        }
    } catch (e) { /* 位置信息未生成完时忽略 */ }
    // 翻页后排队保存进度（内部 1.2 秒防抖）
    scheduleSave()
}

/**
 * 把 pdf.js 的书签树拍平成带 depth 的一维数组。
 * <p>dest 原样保留：它可能是命名目标（字符串）也可能是显式数组，具体解析放到 jumpTo 里做。
 * 声明成 async 只是为了让递归顺序可控（返回值与同步写法一致）。
 */
async function flattenOutline(items, depth = 0, result = []) {
    // getOutline 对无书签的 PDF 返回 null，兜成空数组
    if (!items) return result
    // 按书签顺序遍历，父项在前
    for (const item of items) {
        // title 直接透传（pdf.js 已解好编码）；dest 留给跳转时解析，depth 决定缩进
        result.push({title: item.title, dest: item.dest, depth})
        // 子书签递归，await 保证深层条目也追加完再返回
        if (item.items?.length) await flattenOutline(item.items, depth + 1, result)
    }
    // result 是整棵递归树共用的累加器，子调用往里追加后原地返回，所以这里不需要再合并返回值：
    // 交回去的就是按文档顺序、带 depth 的完整目录，调用方可直接赋给 outline 渲染
    return result
}

/**
 * 把当前页画到 canvas 上。
 * <p>先按容器可用宽高算「适宽/适高」的基准比例，再乘用户 zoom；
 * 同一 canvas 上的上一次渲染必须先 cancel，否则 pdf.js 会抛「canvas 已被占用」。
 */
async function renderPage() {
    // 文档还没加载完或组件已卸载（canvasRef 被置空）时直接返回，避免空指针
    if (!pdf.value || !canvasRef.value) return
    // 有未完成的渲染：先取消，否则新任务会和旧任务抢同一个 2d 上下文，出现半张图
    if (renderTask) {
        // cancel 对已完成的 task 会抛异常，包一层让流程继续
        try {
            renderTask.cancel()
        } catch (e) { /* 已完成的 task 取消失败可以忽略 */ }
        // 清掉句柄，后面会根据新任务重新赋值
        renderTask = null
    }
    // 标记进入渲染（快速连翻时可据此判断是否还在画）
    rendering.value = true
    // 整段 try/finally：无论成功、失败还是被取消，都要把 rendering 复位并保存进度
    try {
        // 取当前页对象（pdf.js 内部有缓存，重复取同一页不会重新下载）
        const pdfPage = await pdf.value.getPage(page.value)
        // 阅读区容器：它的客户区尺寸决定这一页最大能画多大
        const container = viewportRef.value
        // clientWidth/Height 含内边距，要按实际 padding 扣，否则 100% 时纸张比可视区高 28px 会多出一条滚动条
        const cs = container ? getComputedStyle(container) : null
        // 水平内边距合计；拿不到样式时按 CSS 里的 24+24 兜底
        const padX = cs ? parseFloat(cs.paddingLeft) + parseFloat(cs.paddingRight) : 48
        // 垂直内边距合计；兜底值对应 26+34
        const padY = cs ? parseFloat(cs.paddingTop) + parseFloat(cs.paddingBottom) : 60
        // 可用宽度再减 6px 给 1px 边框和滚动条余量；下限 280 防止侧栏展开后算出负值（fit 会变负数直接抛错）
        const availWidth = Math.max((container?.clientWidth || 900) - padX - 6, 280)
        // 可用高度同理；容器还没布局好时按 700 估
        const availHeight = Math.max((container?.clientHeight || 700) - padY - 6, 280)
        // 原始视口（scale 1）只用来读页面宽高
        const base = pdfPage.getViewport({scale: 1})
        // 取宽、高两个方向更「紧」的那个比例，保证整页完整可见（不是裁切）
        const fit = Math.min(availWidth / base.width, availHeight / base.height)
        // 最终视口 = 自适应比例 × 用户缩放
        const viewport = pdfPage.getViewport({scale: fit * zoom.value})
        // 目标画布
        const canvas = canvasRef.value
        // 设备像素比：封顶 2，3 倍 dpr 会让画布像素数变 2.25 倍，渲染明显变慢而肉眼几乎看不出差别
        const dpr = Math.min(window.devicePixelRatio || 1, 2)
        // 画布位图宽度按 dpr 放大（保证高分屏不糊）
        canvas.width = Math.floor(viewport.width * dpr)
        // 画布位图高度同理
        canvas.height = Math.floor(viewport.height * dpr)
        // CSS 宽度取逻辑像素，位图与显示尺寸的差由 transform 补上
        canvas.style.width = `${Math.floor(viewport.width)}px`
        // CSS 高度同理
        canvas.style.height = `${Math.floor(viewport.height)}px`
        // 启动渲染任务：先把上下文与视口交给 pdf.js，再把 dpr 作为变换矩阵塞进去
        const task = pdfPage.render({
            // 取 2d 上下文；每次重绘复用同一块画布，内存恒定
            canvasContext: canvas.getContext('2d'),
            // 上面算好的视口（含 zoom）
            viewport,
            // dpr 为 1 时传 null 省掉一次矩阵乘法（pdf.js 对 null 是支持的）
            transform: dpr !== 1 ? [dpr, 0, 0, dpr, 0, 0] : null
        })
        // 记录句柄，便于下一次 renderPage 或卸载时取消
        renderTask = task
        // 等这一页真正画完（不 await 的话 scheduleSave 会先跑，页码与画面不同步）
        await task.promise
        // 正常完成，清空句柄，避免下次误 cancel 已完成的任务
        renderTask = null
    } catch (e) {
        // 主动取消也会 reject，这类噪音不打印，否则每次快速翻页控制台都红一下
        if (e?.name !== 'RenderingCancelledException') console.error(e)
    } finally {
        // 无论结果如何都退出「渲染中」状态
        rendering.value = false
        // 画面已经换成新页，此时保存进度最准确
        scheduleSave()
    }
}

/**
 * 统一翻页入口：EPUB 交给 rendition 的 next/prev（它自己算分页），PDF 改页码后重绘。
 * @param {number} delta 正数下一页，负数上一页
 */
function go(delta) {
    // EPUB 分支
    if (isEpub.value) {
        // rendition 还没建好（加载中/加载失败）时直接忽略按键，避免空指针
        if (!epubRendition.value) return
        // epubjs 的方法名就是 next / prev，按方向拼出来少写一个分支
        const action = delta > 0 ? 'next' : 'prev'
        // 调用翻页；首/末页会 reject（promise 异常）
        const result = epubRendition.value[action]()
        // 吞掉 reject：翻到书首再按上一页属于正常操作，不该在控制台刷红
        if (result?.catch) result.catch(() => {})
        // EPUB 分支到此结束
        return
    }
    // PDF：改页码后重绘（边界与去重都在 setPage 里）
    setPage(page.value + delta)
}

/**
 * 设置页码：夹到有效区间，同页不重绘。
 * @param {number|string} value 目标页码，允许来自输入框的字符串
 */
function setPage(value) {
    // 先转数字（输入框给的是字符串），NaN 兜成 1；再夹到 [1, total]，total 未知时按 1 页算
    const target = Math.min(Math.max(Number(value) || 1, 1), total.value || 1)
    // 页码没变就不重绘：连点「下一页」到最后一页时不会反复触发一次无意义的渲染
    if (target === page.value) return
    // 更新页码（模板里的页码显示、百分比都跟着变）
    page.value = target
    // 触发重绘；不 await，输入框连续输入时不必等上一张画完
    renderPage()
}

/**
 * 页码输入框的提交回调（失焦或回车时触发）。
 * @param {Event} event 原生 input 事件
 */
function onPageInput(event) {
    // 交给 setPage 做夹取与去重
    setPage(event.target.value)
    // 把处理后的真实页码写回输入框：用户输 99（超出总页数）时能立刻看到被纠正成最后一页
    event.target.value = page.value
}

/**
 * 目录条目点击跳转。
 * <p>EPUB 的 dest 就是章节 href，直接 display；PDF 的 dest 可能是命名目标或显式数组，
 * 要先 getDestination 解析、再用 getPageIndex 换成页码。
 * @param {string|Array} dest 目录条目里的目标
 */
async function jumpTo(dest) {
    // EPUB 分支：href 可以直接喂给 display
    if (isEpub.value) {
        // 跳转可能因为 href 失效而 reject，单独兜住
        try {
            // 先收起目录：窄屏下它是全屏浮层，不收起来就看不到跳过去的正文
            outlineVisible.value = false
            // display 支持 href / CFI / 位置序号，这里传的是 toc 里的 href
            await epubRendition.value?.display(dest)
        } catch (e) {
            // href 失效（书内链接过期）时给一句提示，不用技术性报错吓用户
            ElMessage.warning('无法跳转到该章节')
        }
        // EPUB 分支到此结束
        return
    }
    // PDF 分支：dest 需要两步解析，过程中任何一步失败都可能是坏书签
    try {
        // 命名目标要先解析成显式数组；本来就是数组的直接用
        const resolved = typeof dest === 'string' ? await pdf.value.getDestination(dest) : dest
        // 解析不出目标（书签指向已删除的页）就静默返回，不弹提示更符合预期
        if (!resolved) return
        // resolved[0] 是页面引用对象，换成从 0 开始的页码
        const index = await pdf.value.getPageIndex(resolved[0])
        // 关目录（桌面端是侧栏，关掉让正文占满；移动端是浮层，必须关）
        outlineVisible.value = false
        // 页码从 1 开始，所以 +1
        setPage(index + 1)
    } catch (e) {
        // 解析链上任一步抛错都落到这里，统一提示
        ElMessage.warning('无法跳转到该章节')
    }
}

/**
 * 缩放：EPUB 调字号档位，PDF 调画布缩放。
 * @param {number} delta 每次的增量（±0.1）
 */
function zoomBy(delta) {
    // EPUB：动的是字号
    if (isEpub.value) {
        // 夹到 0.7~1.8；乘 100 取整再除回来，避免 0.1 反复累加出 1.0999999 这种浮点尾巴
        fontScale.value = Math.min(1.8, Math.max(0.7, Math.round((fontScale.value + delta) * 100) / 100))
        // 把档位换算成绝对像素（基准 19px）交给 epubjs，它会重排分页
        epubRendition.value?.themes.fontSize(`${Math.round(19 * fontScale.value)}px`)
        // 字号分支结束
        return
    }
    // PDF：夹到 0.5~3，同样做一次取整消除浮点误差
    zoom.value = Math.min(3, Math.max(0.5, Math.round((zoom.value + delta) * 100) / 100))
    // 按新倍率重绘（会取消正在进行的旧任务）
    renderPage()
}

/** 排队保存进度：1.2 秒防抖，翻页/缩放/滚动都会连续调用，直接发请求会打爆接口 */
function scheduleSave() {
    // 先把上一次的计时器清掉：只有「最后一次操作」之后才真正提交
    if (saveTimer) clearTimeout(saveTimer)
    // 1.2 秒内的后续调用会不断重置这个计时器
    saveTimer = setTimeout(saveProgress, 1200)
}

/**
 * 提交阅读进度（按 (uid,rid) upsert，percent 由后端算）。
 * <p>「尽力而为」：失败不提示、不重试，进度丢一次比弹一串错误更不打扰人。
 */
function saveProgress() {
    // 资源未知或总页数未知时无法表达进度，直接跳过（EPUB 位置生成失败就属于这种情况）
    if (!resource.value || !total.value) return
    // PDF 没加载成功就离开页面时不要写进度，否则会把上一次正常的进度覆盖成第 1 页
    if (!isEpub.value && !pdf.value) return
    // 用「页码/总数」拼快照，既能判重，也能在总数变化（文件被换）时识别为新进度
    const key = `${page.value}/${total.value}`
    // 与上次完全相同就不发请求：卸载时 saveProgress 会被再调一次，这里正好挡住重复写入
    if (key === lastSaved) return
    // 先记快照再发请求：接口失败也不重试，避免离开页面时反复重试把请求拖住
    lastSaved = key
    // 提交进度；两个回调都传空函数，进度保存失败不打扰用户
    apiCampusLibraryProgress({
        // 资源 id
        rid: resource.value.id,
        // 当前页码（PDF 页号 / EPUB locations 序号）
        page: page.value,
        // 总页数，后端据此算 percent
        totalPages: total.value
    }, () => {}, () => {})
}

/** 返回资源详情页：用 push 而不是 router.back()，从收藏/外链直接进来时 back 会退出站外 */
function goBack() {
    // 拼详情页路由，带上当前资源的 id
    router.push(`/index/library/${route.params.id}`)
}

/** 全屏切换：全屏的是 documentElement，这样顶栏和底栏一起进全屏，不会只剩一块阅读区 */
function toggleFullscreen() {
    // 当前不在全屏：请求进入全屏
    if (!document.fullscreenElement) {
        // 部分环境（无用户手势、被 iframe 限制）会 reject，catch 掉当作没点
        document.documentElement.requestFullscreen?.().catch(() => {})
    } else {
        // 已在全屏：退出（同样吞掉 rejection）
        document.exitFullscreen?.().catch(() => {})
    }
}

/**
 * 全局键盘处理：←/→ 翻页，Esc 收目录。
 * @param {KeyboardEvent} event
 */
function onKeydown(event) {
    // 焦点在输入框（页码框）时不能抢方向键，否则用户没法移动光标
    if (event.target instanceof HTMLInputElement) return
    // 左方向键：上一页
    if (event.key === 'ArrowLeft') go(-1)
    // 右方向键：下一页
    else if (event.key === 'ArrowRight') go(1)
    // Esc：收起目录（移动端目录是全屏浮层，没有别的关闭方式）
    else if (event.key === 'Escape') outlineVisible.value = false
}

/** 窗口尺寸变化：200ms 防抖后重排，PDF 重绘、EPUB 让 epubjs 重算分页 */
function onResize() {
    // 拖窗口时 resize 会连发几十次，先清掉上一次的计时器
    if (resizeTimer) clearTimeout(resizeTimer)
    // 200ms 内不再变化才真正处理
    resizeTimer = setTimeout(() => {
        // EPUB：resize() 会让 epubjs 按新容器尺寸重新分页（位置信息不受影响）
        if (isEpub.value) {
            epubRendition.value?.resize()
        } else if (pdf.value) {
            // PDF：按新的可用宽高重算 fit 并重绘；文档未加载完时不必重绘
            renderPage()
        }
    }, 200)
}

// 挂载：注册全局监听并启动加载；监听放在这里是为了组件复用（同路由换 id）时也不会重复注册
onMounted(() => {
    // 键盘翻页监听挂在 window 上，覆盖整页（iframe 内另有一份，见 loadEpub）
    window.addEventListener('keydown', onKeydown)
    // 窗口 resize 监听，用于重排/重绘
    window.addEventListener('resize', onResize)
    // 开始拉详情、初始化阅读器
    load()
})

// 卸载：撤监听、清计时器、补存进度、销毁渲染器，任何一步漏掉都会留下内存或事件泄漏
onBeforeUnmount(() => {
    // 撤掉键盘监听，否则离开页面后按方向键还会触发这个已销毁组件的逻辑
    window.removeEventListener('keydown', onKeydown)
    // 撤掉 resize 监听
    window.removeEventListener('resize', onResize)
    // 清掉待执行的保存计时器（下面会立刻手动保存一次）
    if (saveTimer) clearTimeout(saveTimer)
    // 清掉待执行的重排计时器，避免组件销毁后还去 renderPage
    if (resizeTimer) clearTimeout(resizeTimer)
    // 立即补存一次：最后一次翻页的防抖还没到点就被清理了，不补会丢这一页的进度
    saveProgress()
    // EPUB：必须销毁 rendition 与 book，否则 iframe 和它的事件监听会留在内存里
    if (isEpub.value) {
        // 销毁也可能因为库内部状态异常而抛错，这里只求不打断卸载流程
        try {
            // rendition.destroy 会移除 iframe 并解绑事件
            epubRendition.value?.destroy()
            // book.destroy 释放解析出来的章节内容
            epubBook.value?.destroy()
        } catch (e) { /* ignore */ }
    } else {
        // PDF：先取消可能还在跑的渲染任务，再销毁文档（否则 worker 里那本书会一直占内存）
        try {
            // 取消未完成的渲染，避免它继续往已卸载的 canvas 上画
            renderTask?.cancel()
        } catch (e) { /* ignore */ }
        // 释放 pdf.js 文档（页对象、字体、worker 侧缓存都随它释放）
        pdf.value?.destroy?.()
    }
})
</script>

<template>
    <!-- 阅读器外壳：整屏三段式，height:100vh 且 overflow:hidden，滚动只发生在阅读区里，
         这样顶栏/底栏永远可见，翻页按钮不会被正文顶出视口 -->
    <div class="arc-shell reader-shell">
        <!-- 顶栏：左侧返回、中间书名 + 档案编号、右侧工具组 -->
        <header class="arc-reader__bar">
            <!-- 返回详情页（goBack 用 push，见脚本注释） -->
            <button class="arc-iconbtn" aria-label="返回详情" @click="goBack">
                <archive-icon name="chevron-left"/>
            </button>

            <!-- 书名 + 编号：书名过长用 CSS 省略号，title 属性留原串供悬停查看 -->
            <div class="arc-reader__ident">
                <span class="arc-reader__name" :title="title">{{ title }}</span>
                <archive-code :text="`READ / ${wkCode}`"/>
            </div>

            <!-- 工具组：同一对 A-/A+ 在 EPUB 调字号、在 PDF 调画布缩放 -->
            <div class="arc-reader__tools">
                <!-- 缩小：到达下限就禁用，点了没反应会让人以为按钮坏了 -->
                <button class="arc-iconbtn arc-reader__aa" aria-label="缩小"
                        :disabled="isEpub ? fontScale <= 0.7 : zoom <= 0.5"
                        @click="zoomBy(-0.1)">A&minus;</button>
                <!-- 当前比例：EPUB 显示字号百分比、PDF 显示缩放百分比 -->
                <span class="arc-code arc-reader__zoom">{{ zoomLabel }}</span>
                <!-- 放大：同样在到达上限时禁用（与 zoomBy 里的夹取范围保持一致） -->
                <button class="arc-iconbtn arc-reader__aa" aria-label="放大"
                        :disabled="isEpub ? fontScale >= 1.8 : zoom >= 3"
                        @click="zoomBy(0.1)">A+</button>
                <!-- 竖分隔线：把「缩放」和「目录/全屏」两组工具在视觉上分开 -->
                <span class="arc-reader__sep"></span>
                <!-- 目录开关：outline 为空（无书签的 PDF / 无 toc 的 EPUB）时禁用 -->
                <button class="arc-iconbtn" aria-label="目录" :disabled="!outline.length"
                        @click="outlineVisible = !outlineVisible">
                    <archive-icon name="list"/>
                </button>
                <!-- 全屏：进/出都由 toggleFullscreen 判断当前状态 -->
                <button class="arc-iconbtn" aria-label="全屏" @click="toggleFullscreen">
                    <archive-icon name="expand"/>
                </button>
            </div>
        </header>

        <!-- 次栏：左边章节（或 PDF 总页数），右边阅读百分比，两个都是 computed -->
        <div class="arc-reader__sub">
            <span class="arc-reader__chapter">{{ chapterLabel }}</span>
            <archive-code :text="`${percent}%`"/>
        </div>

        <!-- 主体：目录侧栏（可收起）与阅读区并排；position:relative 给骨架屏/浮层做定位参照 -->
        <div class="arc-reader__body">
            <!-- 目录侧栏：没有条目时整块不渲染，右侧阅读区自动占满 -->
            <aside v-if="outlineVisible && outline.length" class="arc-reader__outline">
                <!-- 目录头：标题 + 关闭按钮（Esc 也能关） -->
                <div class="arc-reader__outline-head">
                    <span class="arc-code">CONTENTS / 目录</span>
                    <button class="arc-iconbtn" aria-label="关闭目录" @click="outlineVisible = false">
                        <archive-icon name="x" :size="15"/>
                    </button>
                </div>
                <!-- 目录条目：序号补零到两位，左缩进按 depth 递增 14px 表达层级 -->
                <div v-for="(item, index) in outline" :key="index" class="arc-reader__outline-item"
                     :style="{paddingLeft: 14 + item.depth * 14 + 'px'}"
                     :title="item.title" @click="jumpTo(item.dest)">
                    <!-- 序号用等宽代码体：从 09 变到 10 位数相同，标题列不会被推着左右晃 -->
                    <span class="arc-code">{{ String(index + 1).padStart(2, '0') }}</span>
                    <span class="arc-reader__outline-title">{{ item.title }}</span>
                </div>
            </aside>

            <!-- 阅读区：PDF 画布与 EPUB iframe 都挂在这块容器里，尺寸变化交给 onResize 处理 -->
            <main ref="viewportRef" class="arc-reader__viewport" :class="{'is-epub': isEpub}">
                <!-- 错误态：文件缺失/损坏时整块替换阅读区，只留「返回详情」这条路 -->
                <div v-if="error" class="arc-reader__error">
                    <span class="arc-code">NOTICE</span>
                    <p class="arc-reader__error-text">{{ error }}</p>
                    <button class="arc-btn arc-btn--outline" @click="goBack">返回详情</button>
                </div>

                <template v-else>
                    <!-- 骨架屏：等详情/文件流期间盖住阅读区，避免白屏闪烁 -->
                    <div v-if="loading" class="arc-reader__loading">
                        <span class="arc-code">LOADING / {{ isEpub ? 'EPUB' : 'PDF' }}</span>
                        <i class="arc-skel" style="width:132px;height:8px;margin-top:12px"></i>
                    </div>
                    <!-- EPUB 挂载点：epubjs 往里插 iframe，所以必须常驻 DOM（v-show 而非 v-if） -->
                    <div v-show="isEpub" ref="epubViewerRef" class="arc-reader__epub"></div>
                    <!-- PDF 画布：全局只有一个，翻页是重绘而不是新建，内存占用恒定 -->
                    <canvas v-show="!isEpub" ref="canvasRef" class="arc-reader__canvas"/>
                </template>
            </main>
        </div>

        <!-- 底栏：上一页 / 当前位置 / 下一页；首末页用 :disabled 而不是隐藏，按钮位置不会跳动 -->
        <footer class="arc-reader__foot">
            <!-- 上一页：第 1 页时禁用（EPUB 的 page 由 relocated 同步，同样适用） -->
            <button class="arc-reader__step" :disabled="page <= 1" @click="go(-1)">
                <archive-icon name="chevron-left" :size="13"/>
                <span>上一页</span>
            </button>
            <!-- 当前位置：total 未知时显示「—」，不显示 0 -->
            <span class="arc-reader__pos">
                <archive-icon name="book-open" :size="15"/>
                <archive-code :text="`${page} / ${total || '—'}`"/>
            </span>
            <!-- 下一页：到最后一页时禁用 -->
            <button class="arc-reader__step" :disabled="page >= total" @click="go(1)">
                <span>下一页</span>
                <archive-icon name="chevron-right" :size="13"/>
            </button>
            <!-- 底栏只有三个槽位：上一页 / 当前位置 / 下一页，DOM 顺序必须按这个写，flex 靠它摆位 -->
        </footer>
    </div>
</template>

<style scoped>
/* 外壳：纵向三段式（顶栏/主体/底栏），撑满整个视口并禁掉外层滚动；
   配合各段 flex:none + 主体 flex:1，保证只有阅读区内部滚动 */
.reader-shell {
    display: flex;
    flex-direction: column;
    /* 100vh 而不是 100%：这个路由不套 IndexView，父级没有确定高度 */
    height: 100vh;
    /* 溢出隐藏，防止目录浮层或画布把整页顶出屏幕 */
    overflow: hidden;
    /* 桌面底色，与纸色形成层次 */
    background: var(--arc-bg);
    /* 默认墨色 */
    color: var(--arc-ink);
}

/* ---- 顶栏：返回 / 书名 + 编号 / 工具 ---- */
.arc-reader__bar {
    display: grid;
    /* 左：固定按钮宽；中：可压缩的书名（minmax(0,1fr) 才允许省略号生效）；右：工具自适应 */
    grid-template-columns: 34px minmax(0, 1fr) auto;
    align-items: center;
    gap: 14px;
    /* 顶栏不参与伸缩，永远保持 60px */
    flex: none;
    height: 60px;
    padding: 0 16px;
    border-bottom: 1px solid var(--arc-hair);
}

/* 书名 + 编号上下两行，整体居中，与左侧返回按钮、右侧工具组对齐 */
.arc-reader__ident {
    display: flex;
    flex-direction: column;
    align-items: center;
    /* grid 子项默认 min-width:auto，不写 0 时超长书名会把整条顶栏撑宽 */
    min-width: 0;
    line-height: 1.2;
}

/* 书名单行省略：46vw 上限保证再长的书名也不会把右侧工具区挤出去 */
.arc-reader__name {
    max-width: 46vw;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
    /* 省略号要靠上面三句加 max-width 一起才成立：漏掉 nowrap 会换行、漏掉 overflow:hidden 会溢出到工具区下面 */
    font-family: var(--arc-font-display);
    font-size: 19px;
    font-weight: 700;
    /* 中文大字号默认偏散，轻微负字距收紧 */
    letter-spacing: -.2px;
}

/* 编号与书名之间留 4px，避免两行贴在一起 */
.arc-reader__ident .arc-code {
    margin-top: 4px;
}

/* 工具组靠右对齐（justify-self 只对 grid 子项生效） */
.arc-reader__tools {
    display: flex;
    align-items: center;
    /* 按钮间距 2px：图标按钮本身有内边距，不需要更大间隔 */
    gap: 2px;
    justify-self: end;
}

/* A-/A+ 用等宽字体，两个按钮宽度一致，点击时不会左右错位 */
.arc-reader__aa {
    font-family: var(--arc-font-code);
    font-size: 11px;
    letter-spacing: .4px;
}

/* 百分比文字固定最小 40px 宽：100% → 50% 位数变化时工具组不会抖动 */
.arc-reader__zoom {
    min-width: 40px;
    text-align: center;
    color: var(--arc-ink-2);
}

/* 1px 竖线分组：左边是缩放，右边是目录/全屏 */
.arc-reader__sep {
    width: 1px;
    height: 16px;
    margin: 0 8px;
    background: var(--arc-hair);
}

/* ---- 次栏：章节 / 页码 ---- */
.arc-reader__sub {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    /* 细条固定高度，不参与伸缩 */
    flex: none;
    height: 34px;
    padding: 0 18px;
    /* 左右 18px 与顶栏一致：章节名和上面的书名左边缘落在同一条竖线上，翻页时视线不用横向重找 */
    border-bottom: 1px solid var(--arc-hair);
    font-size: var(--arc-fs-note);
    color: var(--arc-ink-2);
}

/* 章节名过长（有些 EPUB 标题是一整句）就省略，百分比始终留在右边 */
.arc-reader__chapter {
    min-width: 0;
    /* flex 子项默认 min-width:auto，不显式写 0 就压不下去，下面三句的省略号等于白写 */
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
}

/* ---- 主体 ---- */
.arc-reader__body {
    /* 给窄屏下的目录浮层（position:fixed 之外）和骨架屏留定位参照 */
    position: relative;
    display: flex;
    /* 吃掉顶栏、次栏、底栏之外的全部高度 */
    flex: 1;
    /* 关键：没有 min-height:0 时 flex:1 子项会被内容顶开，阅读区就滚不起来 */
    min-height: 0;
}

/* 目录侧栏：固定 280px，自己滚动，不挤压阅读区的可用宽度计算 */
.arc-reader__outline {
    flex: none;
    width: 280px;
    overflow-y: auto;
    /* 底部多留 28px：最后一条目录不会贴到屏幕边缘 */
    padding: 14px 0 28px;
    background: var(--arc-surface);
    border-right: 1px solid var(--arc-hair);
}

/* 目录头：标题在左、关闭按钮在右，底部一条细线分隔内容 */
.arc-reader__outline-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    /* 左 16px 对齐目录条目的文字起点，右只留 8px 给关闭按钮：标题与按钮各贴自己那一侧 */
    padding: 0 8px 10px 16px;
    margin-bottom: 4px;
    border-bottom: 1px solid var(--arc-hair);
}

/* 目录条目：左 20px 序号列 + 右标题列，baseline 对齐让序号与文字同基线 */
.arc-reader__outline-item {
    display: grid;
    grid-template-columns: 20px minmax(0, 1fr);
    /* 标题列必须写 minmax(0, 1fr)：只写 1fr 时格子会被 max-content 撑开，省略号永远不生效 */
    gap: 8px;
    align-items: baseline;
    /* baseline 而不是 center：序号徽章和标题字号不同，按基线对齐两者才像排在同一行文字上 */
    padding: 7px 16px;
    font-size: var(--arc-fs-note);
    color: var(--arc-ink-2);
    cursor: pointer;
    /* 分隔线用 55% 透明度的浅灰：条目多时靠它分条，但要淡于正文边框，不能把视线拉到目录上 */
    border-bottom: 1px solid rgba(216, 219, 213, .55);
}

/* 悬停：极淡底色 + 提亮文字，提示整行可点 */
.arc-reader__outline-item:hover {
    background: rgba(24, 24, 24, .035);
    color: var(--arc-ink);
}

/* 条目标题单行省略，缩进已由内联 paddingLeft 表达层级 */
.arc-reader__outline-title {
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
}

/* 阅读区：唯一的滚动容器；内容水平居中，放大后可滚动查看 */
.arc-reader__viewport {
    display: flex;
    flex: 1;
    /* 顶部对齐：PDF 页面比容器矮时不会被垂直居中顶得上下乱跳 */
    align-items: flex-start;
    justify-content: center;
    /* 允许被压缩，否则 PDF 放大后会把目录侧栏挤掉 */
    min-width: 0;
    overflow: auto;
    /* 上下留白不对称：底部多 8px，视觉上更像纸堆在桌面 */
    padding: 26px 24px 34px;
    background: var(--arc-bg);
    /* Firefox 的细滚动条 */
    scrollbar-width: thin;
    scrollbar-color: var(--arc-hair-strong) transparent;
}

/* WebKit 滚动条宽度：8px 在 1px 细线风格里最不突兀 */
.arc-reader__viewport::-webkit-scrollbar {
    width: 8px;
    height: 8px;
}

/* 滚动条轨道透明，不额外画一条灰带 */
.arc-reader__viewport::-webkit-scrollbar-track {
    background: transparent;
}

/* 滚动条滑块：用边框色模拟内缩，圆角胶囊，与档案册风格一致 */
.arc-reader__viewport::-webkit-scrollbar-thumb {
    background: var(--arc-hair-strong);
    border: 2px solid var(--arc-bg);
    border-radius: 999px;
}

/* EPUB 模式：iframe 自己撑满，阅读区不居中也不留内边距，避免出现「纸页外面再套一圈白」 */
.arc-reader__viewport.is-epub {
    align-items: stretch;
    padding: 0;
}

/* PDF：一张白纸放在米白桌面上 */
.arc-reader__canvas {
    display: block;
    /* 用户放大到超过容器时缩回容器宽度，靠阅读区滚动看细节而不是横向溢出 */
    max-width: 100%;
    background: var(--arc-surface);
    border: 1px solid var(--arc-hair);
    /* 极浅投影：让纸「浮」在桌面上，不能太重否则像卡片 */
    box-shadow: 0 1px 3px rgba(24, 24, 24, .07);
}

/* EPUB：书页本身在 iframe 里，这里只给它一个居中的「纸页」框 */
.arc-reader__epub {
    width: 100%;
    /* 800px 是中文正文单栏的舒适上限，再宽行长会太长 */
    max-width: 800px;
    height: 100%;
    margin: 0 auto;
    background: var(--arc-paper);
    /* 只画左右两条边线：上下已经被次栏/底栏的线框住了 */
    border-inline: 1px solid var(--arc-hair);
    box-shadow: 0 0 24px rgba(24, 24, 24, .05);
}

/* iframe 由 epubjs 动态插入，scoped 选择器选不到，必须用 :deep 穿透 */
.arc-reader__epub :deep(iframe) {
    border: none;
    display: block;
}

/* 骨架屏：绝对定位铺满阅读区，加载时完全遮住空白画布 */
.arc-reader__loading {
    position: absolute;
    inset: 0;
    display: flex;
    flex-direction: column;
    /* 列方向 + 两向居中：徽章在上、骨架条在下，整组居中，不依赖父级再写 align/justify */
    align-items: center;
    justify-content: center;
    background: var(--arc-bg);
}

/* 错误块：内容不宽，用 margin:auto 在阅读区里居中 */
.arc-reader__error {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 12px;
    /* max-width 限制折行宽度，margin:auto 在 flex 父容器里同时吃掉水平与垂直余量，于是整块自然居中 */
    max-width: 480px;
    margin: auto;
    padding: 40px 24px;
    /* 上下 40px 给错误块呼吸感，左右 24px 保证窄屏下提示文案不被裁掉 */
    text-align: center;
}

/* 错误正文：行高放宽，长提示（如「暂未提供站内阅读文件」）多行也好读 */
.arc-reader__error-text {
    margin: 0;
    /* p 自带上下 1em 外边距，会和父级 gap 叠加，所以必须清零再让 gap 单独决定间距 */
    font-size: var(--arc-fs-body);
    line-height: 1.85;
    color: var(--arc-ink-2);
}

/* ---- 底栏：翻页 ---- */
.arc-reader__foot {
    display: flex;
    align-items: center;
    justify-content: space-between;
    /* 固定高度，正文再长也不会把翻页按钮挤走 */
    flex: none;
    height: 46px;
    padding: 0 16px;
    border-top: 1px solid var(--arc-hair);
}

/* 翻页按钮：透明底 + 无边线，靠 hover 才出现底色，避免底栏显得重 */
.arc-reader__step {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    /* 6px/8px 是 46px 底栏下能给的内边距极限：再小实际点击区就低于 34px，手指容易点偏 */
    padding: 6px 8px;
    border: 0;
    border-radius: 2px;
    background: transparent;
    /* 用 display 字体：中文在衬线底下两个字的按钮会显得瘦弱；透明底色只在 :hover 时上色，底栏才不显重 */
    font-family: var(--arc-font-display);
    font-size: var(--arc-fs-note);
    color: var(--arc-ink-2);
    cursor: pointer;
}

/* 悬停态：:not(:disabled) 是关键，禁用按钮悬停不应该有反馈 */
.arc-reader__step:hover:not(:disabled) {
    color: var(--arc-ink);
    background: rgba(24, 24, 24, .04);
}

/* 禁用态：降透明度 + not-allowed 光标，明确表达「到边界了」 */
.arc-reader__step:disabled {
    color: var(--arc-ink-3);
    opacity: .45;
    cursor: not-allowed;
}

/* 中间页码：图标与数字垂直居中，颜色比按钮更淡，避免和翻页按钮抢注意力 */
.arc-reader__pos {
    display: inline-flex;
    /* inline-flex 而不是 block：页码跟两侧按钮同处一行、按 46px 底栏居中，改成 block 会掉到下一行 */
    align-items: center;
    gap: 8px;
    color: var(--arc-ink-3);
}

/* ---- 窄屏兜底 ---- */
@media (max-width: 767px) {
    /* 顶栏压缩：54px 高、更小间距，给正文多留一行 */
    .arc-reader__bar {
        height: 54px;
        gap: 8px;
        padding: 0 8px;
    }

    /* 书名缩到 40vw、16px：窄屏下工具区更占空间，书名要让位 */
    .arc-reader__name {
        max-width: 40vw;
        font-size: 16px;
    }

    /* 百分比文字和竖分隔线在窄屏隐藏：空间不够，缩放按钮本身已能表达状态 */
    .arc-reader__zoom,
    .arc-reader__sep {
        display: none;
    }

    /* 次栏左右内边距同步收窄 */
    .arc-reader__sub {
        padding: 0 12px;
    }

    /* 目录改成全屏浮层（fixed + inset:0 + z-index），窗口太窄放不下 280px 侧栏 */
    .arc-reader__outline {
        position: fixed;
        inset: 0;
        z-index: 30;
        width: 100%;
        /* 侧栏原有的 border-right 在浮层里必须撤掉，否则右边缘会多出一条贯穿全屏的竖线 */
        border-right: none;
        padding-top: 10px;
    }

    /* 阅读区内边距收窄：手机上 24px 横向留白太奢侈，正文会只剩几列字 */
    .arc-reader__viewport {
        padding: 14px 10px 20px;
    }
}
</style>
