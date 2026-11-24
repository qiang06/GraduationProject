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

const router = useRouter()
// 固定分类（后端 category 就是这几个字符串，不建分类表）
const categories = ['全部', '专业', '文学', '考试', '其他']
const activeCategory = ref('全部')
const keyword = ref('')
const resources = ref([])
const recent = ref(null)      // 「继续阅读」那一本（含 progress）
const loading = ref(false)
const page = ref(1)
const total = ref(0)
const pageSize = 12

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize)))
const sectionTitle = computed(() => (activeCategory.value === '全部' ? '全部资源' : activeCategory.value + '类资源'))
const sectionSub = computed(() => `共 ${total.value} 种 · 按最近更新排序`)

// 只有「继续阅读」那一本需要展示进度，其余书目后端不返回 progress（见 LibraryServiceImpl.list）
const progressId = computed(() => recent.value?.id ?? null)
const progressOf = (id) => (id === progressId.value ? recent.value.progress : null)

/**
 * 拉取书单。target 是目标页码（切分类/搜索时传 1，翻页时传 ArchivePager 给的值）。
 * 「全部」不传 category；关键词做 trim 后再传，空串不传（避免后端按空串匹配）。
 */
function load(target = 1) {
    loading.value = true
    page.value = target
    const params = {page: String(target), size: String(pageSize)}
    if (activeCategory.value !== '全部') params.category = activeCategory.value
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    apiCampusLibrary(params, data => {
        resources.value = data.items || []
        total.value = Number(data.total || 0)
        loading.value = false
    }, message => {
        // 失败也要把 loading 关掉，否则骨架屏会一直挂着
        loading.value = false
        ElMessage.warning(message)
    })
}

/** 切分类：点当前分类不重复请求 */
function selectCategory(category) {
    if (activeCategory.value === category) return
    activeCategory.value = category
    load(1)
}

/** 搜索：回到第一页（后端按标题/作者模糊匹配） */
function search() {
    load(1)
}

/** 取「继续阅读」：失败静默忽略，这一块只是锦上添花，不该挡住书单 */
function loadRecent() {
    apiCampusLibraryContinue(data => {
        recent.value = data || null
    }, () => {})
}

/** 打开详情页：/index/library/:id，站内阅读入口在详情页里 */
function openDetail(item) {
    router.push('/index/library/' + item.id)
}

onMounted(() => {
    load(1)
    loadRecent()
})
</script>

<template>
    <div class="arc-shell lib-shell">
        <div class="arc-backdrop"></div>

        <div class="arc-page lib-page">
            <archive-page-head title="在线图书馆" code="LIBRARY / READING ARCHIVE" mark="阅"/>

            <!-- 分类：等宽文字 chip，选中一条 1.5px 下划线 -->
            <div class="arc-chips">
                <span v-for="category in categories" :key="category" class="arc-chip"
                      :class="{on: activeCategory === category}"
                      role="button" tabindex="0"
                      @click="selectCategory(category)"
                      @keydown.enter.prevent="selectCategory(category)">
                    {{ category }}
                </span>
                <span class="arc-chips__count">{{ loading ? '···' : `${total} 种` }}</span>
            </div>

            <!-- 搜索：1px 底线输入框，不是 el-input 圆角框 -->
            <div class="lib-search">
                <archive-icon name="search" :size="15"/>
                <input v-model="keyword" type="text" placeholder="书名 / 作者" @keyup.enter="search">
                <archive-button variant="text" @click="search">检索</archive-button>
            </div>

            <archive-section-head code="01 / CATALOG" :title="sectionTitle" :subtitle="sectionSub"/>

            <div v-if="loading" class="lib-loading">
                <span v-for="n in 4" :key="n" class="lib-loading__row"></span>
            </div>
            <div v-else class="arc-rows">
                <archive-book-row
                    v-for="item in resources"
                    :key="item.id"
                    :item="item"
                    :progress="progressOf(item.id)"
                    @open="openDetail"
                />
                <div v-if="!resources.length" class="arc-empty">
                    没有找到符合条件的资源，换个关键词或分类试试
                </div>
            </div>

            <archive-pager v-if="totalPages > 1" :page="page" :total-pages="totalPages" @change="load"/>
            <!-- 到底提示：只在有数据且已在最后一页时出现，避免空列表也说「已经到底了」 -->
            <div v-if="!loading && resources.length && page >= totalPages" class="arc-end">已经到底了</div>
        </div>
    </div>
</template>

<style scoped>
.lib-page {
    padding-top: 30px;
    padding-bottom: 40px;
}

/* 搜索行：图标 + 无边框输入 + 纯文字按钮，整体只有一条底线 */
.lib-search {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-top: 12px;
    padding-bottom: 7px;
    border-bottom: 1px solid var(--arc-hair);
    color: var(--arc-ink-3);
}

.lib-search input {
    flex: 1;
    min-width: 0;
    padding: 0;
    border: 0;
    background: transparent;
    font-family: var(--arc-font-display);
    font-size: var(--arc-fs-base);
    color: var(--arc-ink);
    outline: none;
}

.lib-search input::placeholder {
    color: var(--arc-ink-3);
}

/* 骨架：四条发丝线，避免 loading 时页面高度塌掉再撑开 */
.lib-loading {
    display: flex;
    flex-direction: column;
    gap: 20px;
    padding: 18px 0 10px;
}

.lib-loading__row {
    height: 30px;
    border-bottom: 1px solid var(--arc-hair);
    background: linear-gradient(90deg, transparent, rgba(24, 24, 24, .045), transparent);
    background-size: 40% 100%;
    background-repeat: no-repeat;
    animation: lib-shimmer 1.1s var(--arc-ease) infinite;
}

@keyframes lib-shimmer {
    from { background-position: -60% 0; }
    to { background-position: 160% 0; }
}

@media (prefers-reduced-motion: reduce) {
    .lib-loading__row { animation: none; }
}

@media (max-width: 767px) {
    .lib-page {
        padding-top: 22px;
        padding-bottom: 28px;
    }
}
</style>
