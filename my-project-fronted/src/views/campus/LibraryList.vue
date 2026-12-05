<!--
  在线图书馆书单页（校园服务 → 在线图书馆）。
  - 列表走 GET /api/campus/library，支持分类（category）+ 关键词（keyword）+ 分页（page/size=12），
    分类「全部」表示不传 category（和论坛的伪分类不同，这里只是本页的本地状态）。
  - 顶部「继续阅读」来自 GET /api/campus/library/continue-reading，只取最近一本，没有记录时后端返回 data:null。
    进度只在 LibraryService.list 里给「最近阅读」那一本带出来，所以这里按 id 匹配，其余书目没有进度（不额外请求）。
  - 视觉走 Archive 系列组件（ArchivePageHead / ArchiveBookRow / ArchivePager…），不是 Element Plus 表格。
  图书馆不做借阅（无库存/借还/收藏），详见 AGENTS.md 坑 25。
-->
<script setup>
import {computed, onMounted, ref} from 'vue'
import {useRouter} from 'vue-router'
import {ElMessage} from 'element-plus'
import {apiCampusLibrary, apiCampusLibraryContinue} from '@/net/api'
import ArchivePageHead from '@/components/archive/ArchivePageHead.vue'
import ArchiveSectionHead from '@/components/archive/ArchiveSectionHead.vue'
import ArchiveIcon from '@/components/archive/ArchiveIcon.vue'
import ArchiveButton from '@/components/archive/ArchiveButton.vue'
import ArchiveBookRow from '@/components/archive/ArchiveBookRow.vue'
import ArchivePager from '@/components/archive/ArchivePager.vue'

// 只用于跳详情页；本页没有返回上一层的需求，所以不取 useRoute
const router = useRouter()
// 固定分类（后端 category 就是这几个字符串，不建分类表）
const categories = ['全部', '专业', '文学', '考试', '其他']
// 当前选中分类：'全部' 是本地哨兵，请求时不作为 category 传给后端
const activeCategory = ref('全部')
// 搜索框输入的原始值（不 trim），回车或点「检索」才真正请求
const keyword = ref('')
// 当前页书目：ArchiveBookRow 按其中的 id/title/author/cover/fileUrl 渲染
const resources = ref([])
// 「继续阅读」那一本（含 progress）；null 表示没读过任何书，进度条与按钮文案都不会出现
const recent = ref(null)
// 请求进行中标记：控制骨架行与分类右侧的「···」计数，同时防止重复点击翻页
const loading = ref(false)
// 当前页码，从 1 开始；ArchivePager 与「已经到底了」提示都依赖它
const page = ref(1)
// 后端返回的总条数（不是总页数），总页数由它和 pageSize 现算
const total = ref(0)
// 每页条数固定 12：12 能被 2/3/4 整除，列表两列排布时最后一行不会缺格
const pageSize = 12

// 总页数：至少 1 页，否则空列表时 ArchivePager 会算出 0 而显示异常
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize)))
// 区块标题：分类不是「全部」时拼成「X类资源」，让用户一眼确认筛的是哪一类
const sectionTitle = computed(() => (activeCategory.value === '全部' ? '全部资源' : activeCategory.value + '类资源'))
// 区块副标题：总数 + 排序口径（后端固定按 updateTime 倒序，这里如实写在页面上）
const sectionSub = computed(() => `共 ${total.value} 种 · 按最近更新排序`)

// 只有「继续阅读」那一本需要展示进度，其余书目后端不返回 progress（见 LibraryServiceImpl.list）
const progressId = computed(() => recent.value?.id ?? null)
// 按 id 判断某本书是不是「最近阅读」那一本，是就返回它的 progress，否则 null（行内不显示进度）
const progressOf = (id) => (id === progressId.value ? recent.value.progress : null)

/**
 * 拉取书单。target 是目标页码（切分类/搜索时传 1，翻页时传 ArchivePager 给的值）。
 * 「全部」不传 category；关键词做 trim 后再传，空串不传（避免后端按空串匹配）。
 */
function load(target = 1) {
    // 先置 loading：骨架行立刻出现，也顺便挡住翻页/切分类的连点造成重复请求
    loading.value = true
    // 页码以本次请求为准，失败时也保持一致（避免 pager 显示的和实际请求的不是同一页）
    page.value = target
    // 分页参数统一转成字符串：后端 @RequestParam 接收，避免 undefined 被序列化成 "undefined"
    const params = {page: String(target), size: String(pageSize)}
    // 「全部」是前端伪分类，不能作为 category 传下去，否则后端会查出 0 条
    if (activeCategory.value !== '全部') params.category = activeCategory.value
    // 关键词必须先 trim：只有空格时视为未搜索，否则会把用户的空输入当成筛选条件
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    // 成功回调：items 兜底空数组，模板 v-for 才不会因 undefined 报错
    apiCampusLibrary(params, data => {
        resources.value = data.items || []
        // total 兜 0 并强制转数字（后端偶尔返回字符串时 Math.ceil 也能算对）
        total.value = Number(data.total || 0)
        // 数据到手才撤骨架，顺序在赋值之后，避免闪一帧空列表
        loading.value = false
    }, message => {
        // 失败也要把 loading 关掉，否则骨架屏会一直挂着
        loading.value = false
        // 用网络层给的消息提示（401/网络错误），比统一文案更好定位
        ElMessage.warning(message)
    })
}

/** 切分类：点当前分类不重复请求 */
function selectCategory(category) {
    // 点击已是选中的分类直接返回，省一次完全等价的请求
    if (activeCategory.value === category) return
    // 先改状态再请求，chip 的下划线立刻跟手（不等网络返回）
    activeCategory.value = category
    // 换分类必须回第 1 页：否则在第 5 页切到只有 2 页的分类会拿到空列表
    load(1)
}

/** 搜索：回到第一页（后端按标题/作者模糊匹配） */
function search() {
    // 搜索词变化后原来的页码没有意义，统一从第 1 页开始
    load(1)
}

/** 取「继续阅读」：失败静默忽略，这一块只是锦上添花，不该挡住书单 */
function loadRecent() {
    // 成功回调：后端没记录时返回 null，这里再兜一次，保证 recent 只会是对象或 null
    apiCampusLibraryContinue(data => {
        recent.value = data || null
    }, () => {})
}

/** 打开详情页：/index/library/:id，站内阅读入口在详情页里 */
function openDetail(item) {
    // 只带 id 跳路由，详情页自己再拉一次完整数据（含 progress），避免两个页面各存一份可能失同步
    router.push('/index/library/' + item.id)
}

// 首次进入：并行发两个请求（书单 + 继续阅读），互不阻塞，谁先回来先渲染谁
onMounted(() => {
    // 书单从第 1 页开始
    load(1)
    // 继续阅读单独拉，失败不影响书单
    loadRecent()
})
</script>

<template>
    <!-- 档案册外壳：背景纸纹与内容容器分离，切换到窄屏时只改 arc-page 的内边距 -->
    <div class="arc-shell lib-shell">
        <div class="arc-backdrop"></div>

        <div class="arc-page lib-page">
            <!-- 页头：标题 + 右侧编号/印记，纯展示组件 -->
            <archive-page-head title="在线图书馆" code="LIBRARY / READING ARCHIVE" mark="阅"/>

            <!-- 分类：等宽文字 chip，选中一条 1.5px 下划线 -->
            <div class="arc-chips">
                <!-- 渲染 categories 里的固定四项；key 用分类名（后端就是这个字符串，天然唯一） -->
                <span v-for="category in categories" :key="category" class="arc-chip"
                      :class="{on: activeCategory === category}"
                      role="button" tabindex="0"
                      @click="selectCategory(category)"
                      @keydown.enter.prevent="selectCategory(category)">
                    {{ category }}
                </span>
                <!-- 右侧计数：加载中显示三个点，避免显示上一次的旧总数造成误解 -->
                <span class="arc-chips__count">{{ loading ? '···' : `${total} 种` }}</span>
            </div>

            <!-- 搜索：1px 底线输入框，不是 el-input 圆角框 -->
            <div class="lib-search">
                <archive-icon name="search" :size="15"/>
                <!-- 回车与「检索」按钮走同一个 search()，保持两种交互行为一致 -->
                <input v-model="keyword" type="text" placeholder="书名 / 作者" @keyup.enter="search">
                <archive-button variant="text" @click="search">检索</archive-button>
            </div>

            <!-- 区块头：标题随分类变化，副标题给出总数与排序口径 -->
            <archive-section-head code="01 / CATALOG" :title="sectionTitle" :subtitle="sectionSub"/>

            <div v-if="loading" class="lib-loading">
                <!-- 4 条骨架行，数量与首屏可见行数接近，换页时高度不会大幅跳动 -->
                <span v-for="n in 4" :key="n" class="lib-loading__row"></span>
            </div>
            <div v-else class="arc-rows">
                <!-- 单行书目：progress 只对「最近阅读」那一本非空，其余为 null 不显示进度 -->
                <archive-book-row
                    v-for="item in resources"
                    :key="item.id"
                    :item="item"
                    :progress="progressOf(item.id)"
                    @open="openDetail"
                />
                <!-- 空态：放在列表容器内部，骨架消失后不会出现「既没数据也没提示」的空白页 -->
                <div v-if="!resources.length" class="arc-empty">
                    没有找到符合条件的资源，换个关键词或分类试试
                </div>
            </div>

            <!-- 分页器：只有一页时不渲染，省掉无意义的控件；换页直接把子组件给的页码交给 load -->
            <archive-pager v-if="totalPages > 1" :page="page" :total-pages="totalPages" @change="load"/>
            <!-- 到底提示：只在有数据且已在最后一页时出现，避免空列表也说「已经到底了」 -->
            <div v-if="!loading && resources.length && page >= totalPages" class="arc-end">已经到底了</div>
        </div>
    </div>
</template>

<style scoped>
/* 页面上下留白：顶部让页头不贴边，底部给「已经到底了」留呼吸空间 */
.lib-page {
    padding-top: 30px;
    padding-bottom: 40px;
}

/* 搜索行：图标 + 无边框输入 + 纯文字按钮，整体只有一条底线 */
.lib-search {
    /* 图标/输入/按钮横向排列并垂直居中 */
    display: flex;
    align-items: center;
    /* 8px 间距够区分控件，又不会把输入区挤窄 */
    gap: 8px;
    /* 与上方分类 chip 拉开距离，避免两组控件视觉粘连 */
    margin-top: 12px;
    /* 底线紧贴文字：输入框本身没有边框，靠容器下边距营造「纸面书写线」 */
    padding-bottom: 7px;
    /* 1px 发丝线是这套档案册风格唯一的分隔手段 */
    border-bottom: 1px solid var(--arc-hair);
    /* 图标与占位符都继承这个次级墨色 */
    color: var(--arc-ink-3);
}

/* 输入框：去掉原生外观，只保留文字 */
.lib-search input {
    /* 占满图标与按钮之间的剩余宽度，点击空白处也能聚焦 */
    flex: 1;
    /* 允许收缩到 0，否则长 placeholder 在窄屏会把「检索」按钮顶出容器 */
    min-width: 0;
    /* 清掉默认内边距，让文字与底线对齐 */
    padding: 0;
    border: 0;
    background: transparent;
    /* 用衬线展示字体，与档案册的「印刷体」气质一致 */
    font-family: var(--arc-font-display);
    font-size: var(--arc-fs-base);
    /* 输入内容用主墨色，和占位符区分开 */
    color: var(--arc-ink);
    /* 去掉聚焦时的浏览器描边，焦点态由底线体现（外层 border-bottom 常显） */
    outline: none;
}

/* 占位符：降级到三级墨色，避免和真实输入内容混淆 */
.lib-search input::placeholder {
    color: var(--arc-ink-3);
}

/* 骨架：四条发丝线，避免 loading 时页面高度塌掉再撑开 */
.lib-loading {
    /* 纵向排列，行距与真实书单行高接近 */
    display: flex;
    flex-direction: column;
    gap: 20px;
    /* 上多下少，和真实列表的首行位置对齐 */
    padding: 18px 0 10px;
}

/* 单条骨架行：底部发丝线 + 一道高光，共同构成「正在读取」的观感 */
.lib-loading__row {
    /* 30px 接近一行书目的高度 */
    height: 30px;
    /* 底线让骨架看起来就是列表本身，而不是灰色块 */
    border-bottom: 1px solid var(--arc-hair);
    /* 高光渐变只有中间亮，两端透明，配合动画做扫光 */
    background: linear-gradient(90deg, transparent, rgba(24, 24, 24, .045), transparent);
    /* 高光带宽度取 40%，循环时看起来像一道窄光在扫 */
    background-size: 40% 100%;
    /* 必须 no-repeat，否则高光会平铺成整行变色 */
    background-repeat: no-repeat;
    /* 1.1s 一个来回，缓动曲线复用全局变量，和页面其他动效节奏一致 */
    animation: lib-shimmer 1.1s var(--arc-ease) infinite;
}

/* 扫光关键帧：从容器左侧外进入、右侧外离场，形成连续循环 */
@keyframes lib-shimmer {
    /* 起点在 -60%，高光完全在框外，避免动画开始的第一帧就出现跳变 */
    from { background-position: -60% 0; }
    /* 终点 160%，配合 40% 宽度保证高光整条移出右侧 */
    to { background-position: 160% 0; }
}

/* 无障碍：系统开启「减少动态效果」时停掉扫光，只留静态骨架线 */
@media (prefers-reduced-motion: reduce) {
    .lib-loading__row { animation: none; }
}

/* 窄屏：收紧上下留白，让首屏能多露出一行书目 */
@media (max-width: 767px) {
    .lib-page {
        padding-top: 22px;
        padding-bottom: 28px;
    }
}
</style>
