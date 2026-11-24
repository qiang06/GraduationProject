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
-->
<script setup>
import {computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import axios from 'axios'
import {ElMessage} from 'element-plus'
import {accessHeader} from '@/net'
import ArchiveCode from '@/components/archive/ArchiveCode.vue'
import ArchiveIcon from '@/components/archive/ArchiveIcon.vue'
import {apiCampusLibraryDetail, apiCampusLibraryProgress} from '@/net/api'
import * as pdfjsLib from 'pdfjs-dist'
import workerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url'
import ePub from 'epubjs'

pdfjsLib.GlobalWorkerOptions.workerSrc = workerUrl

const route = useRoute()
const router = useRouter()

const loading = ref(true)
const rendering = ref(false)
const error = ref('')
const resource = ref(null)
const pdf = shallowRef(null)
const epubBook = shallowRef(null)
const epubRendition = shallowRef(null)
const page = ref(1)
const total = ref(0)
const zoom = ref(1)
const fontScale = ref(1)
const outline = ref([])
const outlineVisible = ref(false)
const canvasRef = ref(null)
const viewportRef = ref(null)
const epubViewerRef = ref(null)

let renderTask = null
let saveTimer = null
let resizeTimer = null
let lastSaved = ''

const title = computed(() => resource.value?.title || '在线阅读')
const isEpub = computed(() => (resource.value?.fileType || '').toLowerCase() === 'epub')
const percent = computed(() => total.value ? Math.round(page.value * 100 / total.value) : 0)
const zoomLabel = computed(() => `${Math.round((isEpub.value ? fontScale.value : zoom.value) * 100)}%`)

/* ---- 档案册风格用的展示字段（纯展示，不参与渲染逻辑） ---- */
const wkCode = computed(() => 'WK-' + String(resource.value?.id ?? 0).padStart(5, '0'))
const currentHref = ref('')

/** 顶栏下面那行的左半边：EPUB 显示当前章节名，PDF 显示总页数 */
const chapterLabel = computed(() => {
    if (!resource.value) return ''
    if (!isEpub.value) return `PDF · 共 ${total.value || '—'} 页`
    const hit = currentHref.value
        ? [...outline.value].reverse().find(item => String(item.dest || '').split('#')[0] === currentHref.value)
        : null
    return hit?.title || 'EPUB · 分页阅读'
})

async function load() {
    loading.value = true
    error.value = ''
    apiCampusLibraryDetail(route.params.id, async (data) => {
        resource.value = data
        if (!data.fileUrl) {
            error.value = '该资源暂未提供站内阅读文件，可返回详情页查看外链'
            loading.value = false
            return
        }
        if (isEpub.value) {
            await loadEpub(data)
            return
        }
        try {
            const task = pdfjsLib.getDocument({
                url: `${axios.defaults.baseURL || ''}/api/campus/library/${data.id}/file`,
                httpHeaders: accessHeader()
            })
            pdf.value = await task.promise
            total.value = pdf.value.numPages
            const saved = Number(data.progress?.page || 1)
            page.value = Math.min(Math.max(saved, 1), total.value)
            outline.value = await flattenOutline(await pdf.value.getOutline().catch(() => null))
            loading.value = false
            await nextTick()
            await renderPage()
        } catch (e) {
            console.error(e)
            error.value = 'PDF 加载失败，请确认文件是否正常'
            loading.value = false
        }
    }, message => {
        loading.value = false
        error.value = message
        ElMessage.warning(message)
    })
}

async function loadEpub(data) {
    try {
        const response = await axios.get(
            `${axios.defaults.baseURL || ''}/api/campus/library/${data.id}/file`,
            {responseType: 'arraybuffer', headers: accessHeader()}
        )
        const book = ePub(response.data)
        epubBook.value = book
        await book.ready
        await nextTick()
        const rendition = book.renderTo(epubViewerRef.value, {
            width: '100%',
            height: '100%',
            flow: 'paginated',
            spread: 'none',
            allowScriptedContent: false
        })
        epubRendition.value = rendition
        // 书页排版：纸色/墨色 + 衬线体，字号基准 19px 由 themes.fontSize 按档位叠加
        rendition.themes.register('archive', {
            body: {
                color: '#2A2E28',
                background: '#FAF8F4',
                'font-family': '"Noto Serif SC", "Source Han Serif SC", "Songti SC", Georgia, serif',
                'font-size': '19px',
                'line-height': '1.72',
                'letter-spacing': '.1px',
                'text-align': 'justify',
                padding: '28px 46px',
                'box-sizing': 'border-box'
            },
            p: {margin: '0 0 12px', 'text-indent': '0'},
            img: {'max-width': '100%', height: 'auto'},
            'h1, h2, h3': {'font-weight': '700', 'letter-spacing': '-.3px', margin: '1.2em 0 .6em'}
        })
        rendition.themes.select('archive')
        rendition.themes.fontSize(`${Math.round(19 * fontScale.value)}px`)
        try {
            const nav = await book.loaded.navigation
            outline.value = flattenNav(nav.toc)
        } catch (e) {
            outline.value = []
        }
        try {
            // 每 600 字符一个「位置」：一屏正文约 700~800 字，这样每次翻页页码一定会变，
            // 用 1200 时会出现「按了方向键正文动了但页码不动」的错觉（EPUB 没有真实纸书页码）。
            await book.locations.generate(600)
            total.value = book.locations.length()
        } catch (e) {
            console.warn('EPUB 位置信息生成失败，进度将按百分比估算', e)
            total.value = 0
        }
        const saved = Number(data.progress?.page || 1)
        page.value = Math.min(Math.max(saved, 1), Math.max(total.value, 1))
        let startCfi = null
        if (total.value > 1 && page.value > 1) {
            startCfi = book.locations.cfiFromLocation(page.value - 1)
        }
        await rendition.display(startCfi || undefined)
        rendition.on('relocated', onEpubRelocated)
        rendition.on('keydown', (event) => {
            if (event.key === 'ArrowLeft') go(-1)
            else if (event.key === 'ArrowRight') go(1)
        })
        loading.value = false
    } catch (e) {
        console.error(e)
        error.value = 'EPUB 加载失败，请确认文件是否正常'
        loading.value = false
    }
}

function flattenNav(items, depth = 0, result = []) {
    if (!items) return result
    for (const item of items) {
        result.push({title: item.label?.trim() || '未命名', dest: item.href, depth})
        if (item.subitems?.length) flattenNav(item.subitems, depth + 1, result)
    }
    return result
}

function onEpubRelocated(location) {
    if (location?.start?.href) currentHref.value = location.start.href
    try {
        const cfi = location?.start?.cfi
        if (cfi && total.value && epubBook.value?.locations) {
            const index = epubBook.value.locations.locationFromCfi(cfi)
            if (typeof index === 'number' && index >= 0) {
                page.value = index + 1
            }
        }
    } catch (e) { /* 位置信息未生成完时忽略 */ }
    scheduleSave()
}

async function flattenOutline(items, depth = 0, result = []) {
    if (!items) return result
    for (const item of items) {
        result.push({title: item.title, dest: item.dest, depth})
        if (item.items?.length) await flattenOutline(item.items, depth + 1, result)
    }
    return result
}

async function renderPage() {
    if (!pdf.value || !canvasRef.value) return
    if (renderTask) {
        try {
            renderTask.cancel()
        } catch (e) { /* 已完成的 task 取消失败可以忽略 */ }
        renderTask = null
    }
    rendering.value = true
    try {
        const pdfPage = await pdf.value.getPage(page.value)
        const container = viewportRef.value
        // clientWidth/Height 含内边距，要按实际 padding 扣，否则 100% 时纸张比可视区高 28px 会多出一条滚动条
        const cs = container ? getComputedStyle(container) : null
        const padX = cs ? parseFloat(cs.paddingLeft) + parseFloat(cs.paddingRight) : 48
        const padY = cs ? parseFloat(cs.paddingTop) + parseFloat(cs.paddingBottom) : 60
        const availWidth = Math.max((container?.clientWidth || 900) - padX - 6, 280)
        const availHeight = Math.max((container?.clientHeight || 700) - padY - 6, 280)
        const base = pdfPage.getViewport({scale: 1})
        const fit = Math.min(availWidth / base.width, availHeight / base.height)
        const viewport = pdfPage.getViewport({scale: fit * zoom.value})
        const canvas = canvasRef.value
        const dpr = Math.min(window.devicePixelRatio || 1, 2)
        canvas.width = Math.floor(viewport.width * dpr)
        canvas.height = Math.floor(viewport.height * dpr)
        canvas.style.width = `${Math.floor(viewport.width)}px`
        canvas.style.height = `${Math.floor(viewport.height)}px`
        const task = pdfPage.render({
            canvasContext: canvas.getContext('2d'),
            viewport,
            transform: dpr !== 1 ? [dpr, 0, 0, dpr, 0, 0] : null
        })
        renderTask = task
        await task.promise
        renderTask = null
    } catch (e) {
        if (e?.name !== 'RenderingCancelledException') console.error(e)
    } finally {
        rendering.value = false
        scheduleSave()
    }
}

function go(delta) {
    if (isEpub.value) {
        if (!epubRendition.value) return
        const action = delta > 0 ? 'next' : 'prev'
        const result = epubRendition.value[action]()
        if (result?.catch) result.catch(() => {})
        return
    }
    setPage(page.value + delta)
}

function setPage(value) {
    const target = Math.min(Math.max(Number(value) || 1, 1), total.value || 1)
    if (target === page.value) return
    page.value = target
    renderPage()
}

function onPageInput(event) {
    setPage(event.target.value)
    event.target.value = page.value
}

async function jumpTo(dest) {
    if (isEpub.value) {
        try {
            outlineVisible.value = false
            await epubRendition.value?.display(dest)
        } catch (e) {
            ElMessage.warning('无法跳转到该章节')
        }
        return
    }
    try {
        const resolved = typeof dest === 'string' ? await pdf.value.getDestination(dest) : dest
        if (!resolved) return
        const index = await pdf.value.getPageIndex(resolved[0])
        outlineVisible.value = false
        setPage(index + 1)
    } catch (e) {
        ElMessage.warning('无法跳转到该章节')
    }
}

function zoomBy(delta) {
    if (isEpub.value) {
        fontScale.value = Math.min(1.8, Math.max(0.7, Math.round((fontScale.value + delta) * 100) / 100))
        epubRendition.value?.themes.fontSize(`${Math.round(19 * fontScale.value)}px`)
        return
    }
    zoom.value = Math.min(3, Math.max(0.5, Math.round((zoom.value + delta) * 100) / 100))
    renderPage()
}

function scheduleSave() {
    if (saveTimer) clearTimeout(saveTimer)
    saveTimer = setTimeout(saveProgress, 1200)
}

function saveProgress() {
    if (!resource.value || !total.value) return
    if (!isEpub.value && !pdf.value) return
    const key = `${page.value}/${total.value}`
    if (key === lastSaved) return
    lastSaved = key
    apiCampusLibraryProgress({
        rid: resource.value.id,
        page: page.value,
        totalPages: total.value
    }, () => {}, () => {})
}

function goBack() {
    router.push(`/index/library/${route.params.id}`)
}

function toggleFullscreen() {
    if (!document.fullscreenElement) {
        document.documentElement.requestFullscreen?.().catch(() => {})
    } else {
        document.exitFullscreen?.().catch(() => {})
    }
}

function onKeydown(event) {
    if (event.target instanceof HTMLInputElement) return
    if (event.key === 'ArrowLeft') go(-1)
    else if (event.key === 'ArrowRight') go(1)
    else if (event.key === 'Escape') outlineVisible.value = false
}

function onResize() {
    if (resizeTimer) clearTimeout(resizeTimer)
    resizeTimer = setTimeout(() => {
        if (isEpub.value) {
            epubRendition.value?.resize()
        } else if (pdf.value) {
            renderPage()
        }
    }, 200)
}

onMounted(() => {
    window.addEventListener('keydown', onKeydown)
    window.addEventListener('resize', onResize)
    load()
})

onBeforeUnmount(() => {
    window.removeEventListener('keydown', onKeydown)
    window.removeEventListener('resize', onResize)
    if (saveTimer) clearTimeout(saveTimer)
    if (resizeTimer) clearTimeout(resizeTimer)
    saveProgress()
    if (isEpub.value) {
        try {
            epubRendition.value?.destroy()
            epubBook.value?.destroy()
        } catch (e) { /* ignore */ }
    } else {
        try {
            renderTask?.cancel()
        } catch (e) { /* ignore */ }
        pdf.value?.destroy?.()
    }
})
</script>

<template>
    <div class="arc-shell reader-shell">
        <header class="arc-reader__bar">
            <button class="arc-iconbtn" aria-label="返回详情" @click="goBack">
                <archive-icon name="chevron-left"/>
            </button>

            <div class="arc-reader__ident">
                <span class="arc-reader__name" :title="title">{{ title }}</span>
                <archive-code :text="`READ / ${wkCode}`"/>
            </div>

            <div class="arc-reader__tools">
                <button class="arc-iconbtn arc-reader__aa" aria-label="缩小"
                        :disabled="isEpub ? fontScale <= 0.7 : zoom <= 0.5"
                        @click="zoomBy(-0.1)">A&minus;</button>
                <span class="arc-code arc-reader__zoom">{{ zoomLabel }}</span>
                <button class="arc-iconbtn arc-reader__aa" aria-label="放大"
                        :disabled="isEpub ? fontScale >= 1.8 : zoom >= 3"
                        @click="zoomBy(0.1)">A+</button>
                <span class="arc-reader__sep"></span>
                <button class="arc-iconbtn" aria-label="目录" :disabled="!outline.length"
                        @click="outlineVisible = !outlineVisible">
                    <archive-icon name="list"/>
                </button>
                <button class="arc-iconbtn" aria-label="全屏" @click="toggleFullscreen">
                    <archive-icon name="expand"/>
                </button>
            </div>
        </header>

        <div class="arc-reader__sub">
            <span class="arc-reader__chapter">{{ chapterLabel }}</span>
            <archive-code :text="`${percent}%`"/>
        </div>

        <div class="arc-reader__body">
            <aside v-if="outlineVisible && outline.length" class="arc-reader__outline">
                <div class="arc-reader__outline-head">
                    <span class="arc-code">CONTENTS / 目录</span>
                    <button class="arc-iconbtn" aria-label="关闭目录" @click="outlineVisible = false">
                        <archive-icon name="x" :size="15"/>
                    </button>
                </div>
                <div v-for="(item, index) in outline" :key="index" class="arc-reader__outline-item"
                     :style="{paddingLeft: 14 + item.depth * 14 + 'px'}"
                     :title="item.title" @click="jumpTo(item.dest)">
                    <span class="arc-code">{{ String(index + 1).padStart(2, '0') }}</span>
                    <span class="arc-reader__outline-title">{{ item.title }}</span>
                </div>
            </aside>

            <main ref="viewportRef" class="arc-reader__viewport" :class="{'is-epub': isEpub}">
                <div v-if="error" class="arc-reader__error">
                    <span class="arc-code">NOTICE</span>
                    <p class="arc-reader__error-text">{{ error }}</p>
                    <button class="arc-btn arc-btn--outline" @click="goBack">返回详情</button>
                </div>

                <template v-else>
                    <div v-if="loading" class="arc-reader__loading">
                        <span class="arc-code">LOADING / {{ isEpub ? 'EPUB' : 'PDF' }}</span>
                        <i class="arc-skel" style="width:132px;height:8px;margin-top:12px"></i>
                    </div>
                    <div v-show="isEpub" ref="epubViewerRef" class="arc-reader__epub"></div>
                    <canvas v-show="!isEpub" ref="canvasRef" class="arc-reader__canvas"/>
                </template>
            </main>
        </div>

        <footer class="arc-reader__foot">
            <button class="arc-reader__step" :disabled="page <= 1" @click="go(-1)">
                <archive-icon name="chevron-left" :size="13"/>
                <span>上一页</span>
            </button>
            <span class="arc-reader__pos">
                <archive-icon name="book-open" :size="15"/>
                <archive-code :text="`${page} / ${total || '—'}`"/>
            </span>
            <button class="arc-reader__step" :disabled="page >= total" @click="go(1)">
                <span>下一页</span>
                <archive-icon name="chevron-right" :size="13"/>
            </button>
        </footer>
    </div>
</template>

<style scoped>
.reader-shell {
    display: flex;
    flex-direction: column;
    height: 100vh;
    overflow: hidden;
    background: var(--arc-bg);
    color: var(--arc-ink);
}

/* ---- 顶栏：返回 / 书名 + 编号 / 工具 ---- */
.arc-reader__bar {
    display: grid;
    grid-template-columns: 34px minmax(0, 1fr) auto;
    align-items: center;
    gap: 14px;
    flex: none;
    height: 60px;
    padding: 0 16px;
    border-bottom: 1px solid var(--arc-hair);
}

.arc-reader__ident {
    display: flex;
    flex-direction: column;
    align-items: center;
    min-width: 0;
    line-height: 1.2;
}

.arc-reader__name {
    max-width: 46vw;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
    font-family: var(--arc-font-display);
    font-size: 19px;
    font-weight: 700;
    letter-spacing: -.2px;
}

.arc-reader__ident .arc-code {
    margin-top: 4px;
}

.arc-reader__tools {
    display: flex;
    align-items: center;
    gap: 2px;
    justify-self: end;
}

.arc-reader__aa {
    font-family: var(--arc-font-code);
    font-size: 11px;
    letter-spacing: .4px;
}

.arc-reader__zoom {
    min-width: 40px;
    text-align: center;
    color: var(--arc-ink-2);
}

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
    flex: none;
    height: 34px;
    padding: 0 18px;
    border-bottom: 1px solid var(--arc-hair);
    font-size: var(--arc-fs-note);
    color: var(--arc-ink-2);
}

.arc-reader__chapter {
    min-width: 0;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
}

/* ---- 主体 ---- */
.arc-reader__body {
    position: relative;
    display: flex;
    flex: 1;
    min-height: 0;
}

.arc-reader__outline {
    flex: none;
    width: 280px;
    overflow-y: auto;
    padding: 14px 0 28px;
    background: var(--arc-surface);
    border-right: 1px solid var(--arc-hair);
}

.arc-reader__outline-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 0 8px 10px 16px;
    margin-bottom: 4px;
    border-bottom: 1px solid var(--arc-hair);
}

.arc-reader__outline-item {
    display: grid;
    grid-template-columns: 20px minmax(0, 1fr);
    gap: 8px;
    align-items: baseline;
    padding: 7px 16px;
    font-size: var(--arc-fs-note);
    color: var(--arc-ink-2);
    cursor: pointer;
    border-bottom: 1px solid rgba(216, 219, 213, .55);
}

.arc-reader__outline-item:hover {
    background: rgba(24, 24, 24, .035);
    color: var(--arc-ink);
}

.arc-reader__outline-title {
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
}

.arc-reader__viewport {
    display: flex;
    flex: 1;
    align-items: flex-start;
    justify-content: center;
    min-width: 0;
    overflow: auto;
    padding: 26px 24px 34px;
    background: var(--arc-bg);
    scrollbar-width: thin;
    scrollbar-color: var(--arc-hair-strong) transparent;
}

.arc-reader__viewport::-webkit-scrollbar {
    width: 8px;
    height: 8px;
}

.arc-reader__viewport::-webkit-scrollbar-track {
    background: transparent;
}

.arc-reader__viewport::-webkit-scrollbar-thumb {
    background: var(--arc-hair-strong);
    border: 2px solid var(--arc-bg);
    border-radius: 999px;
}

.arc-reader__viewport.is-epub {
    align-items: stretch;
    padding: 0;
}

/* PDF：一张白纸放在米白桌面上 */
.arc-reader__canvas {
    display: block;
    max-width: 100%;
    background: var(--arc-surface);
    border: 1px solid var(--arc-hair);
    box-shadow: 0 1px 3px rgba(24, 24, 24, .07);
}

/* EPUB：书页本身在 iframe 里，这里只给它一个居中的「纸页」框 */
.arc-reader__epub {
    width: 100%;
    max-width: 800px;
    height: 100%;
    margin: 0 auto;
    background: var(--arc-paper);
    border-inline: 1px solid var(--arc-hair);
    box-shadow: 0 0 24px rgba(24, 24, 24, .05);
}

.arc-reader__epub :deep(iframe) {
    border: none;
    display: block;
}

.arc-reader__loading {
    position: absolute;
    inset: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    background: var(--arc-bg);
}

.arc-reader__error {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 12px;
    max-width: 480px;
    margin: auto;
    padding: 40px 24px;
    text-align: center;
}

.arc-reader__error-text {
    margin: 0;
    font-size: var(--arc-fs-body);
    line-height: 1.85;
    color: var(--arc-ink-2);
}

/* ---- 底栏：翻页 ---- */
.arc-reader__foot {
    display: flex;
    align-items: center;
    justify-content: space-between;
    flex: none;
    height: 46px;
    padding: 0 16px;
    border-top: 1px solid var(--arc-hair);
}

.arc-reader__step {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    padding: 6px 8px;
    border: 0;
    border-radius: 2px;
    background: transparent;
    font-family: var(--arc-font-display);
    font-size: var(--arc-fs-note);
    color: var(--arc-ink-2);
    cursor: pointer;
}

.arc-reader__step:hover:not(:disabled) {
    color: var(--arc-ink);
    background: rgba(24, 24, 24, .04);
}

.arc-reader__step:disabled {
    color: var(--arc-ink-3);
    opacity: .45;
    cursor: not-allowed;
}

.arc-reader__pos {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    color: var(--arc-ink-3);
}

/* ---- 窄屏兜底 ---- */
@media (max-width: 767px) {
    .arc-reader__bar {
        height: 54px;
        gap: 8px;
        padding: 0 8px;
    }

    .arc-reader__name {
        max-width: 40vw;
        font-size: 16px;
    }

    .arc-reader__zoom,
    .arc-reader__sep {
        display: none;
    }

    .arc-reader__sub {
        padding: 0 12px;
    }

    .arc-reader__outline {
        position: fixed;
        inset: 0;
        z-index: 30;
        width: 100%;
        border-right: none;
        padding-top: 10px;
    }

    .arc-reader__viewport {
        padding: 14px 10px 20px;
    }
}
</style>
