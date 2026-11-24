<!--
  图书馆 · 资源详情（/index/library/:id，档案册风格）

  结构：书封 + 编号/标题/元信息/简介/进度/操作 —— 第二行两栏「阅读说明 / 文件规格」。
  视觉规则见 docs/library-redesign/01-设计规范.md；这里只保留原页面的数据与跳转逻辑。
  只有 fileUrl 存在时才出现「在线阅读 / 继续阅读」（进 /read/:id 全屏阅读器），progress 来自后端
  按 (uid,rid) 存的阅读进度；封面走 /images/**，文件流不经过这里。
-->
<script setup>
import {computed, onMounted, ref} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import axios from 'axios'
import {ElMessage} from 'element-plus'
import {apiCampusLibraryDetail} from '@/net/api'
import ArchiveCode from '@/components/archive/ArchiveCode.vue'
import ArchiveButton from '@/components/archive/ArchiveButton.vue'
import ArchiveIcon from '@/components/archive/ArchiveIcon.vue'
import ArchiveSectionHead from '@/components/archive/ArchiveSectionHead.vue'

const route = useRoute()
const router = useRouter()
const resource = ref(null)
const loading = ref(true)

const hasFile = computed(() => !!resource.value?.fileUrl)
const progress = computed(() => resource.value?.progress || null)

const wkCode = computed(() => 'WK-' + String(resource.value?.id ?? 0).padStart(5, '0'))
const coverNo = computed(() => 'NO.' + (resource.value?.id ?? 0))

/** PDF · 466 KB —— 没有站内文件时给「外部链接」 */
const fileLine = computed(() => {
    const r = resource.value
    if (!r) return ''
    if (!r.fileUrl) return r.url ? '外部链接' : '暂无可读文件'
    return [(r.fileType || 'pdf').toUpperCase(), formatSize(r.fileSize)].filter(Boolean).join(' · ')
})

/** 入库日期（取 updateTime，后端 VO 只暴露这个时间字段） */
const stamp = computed(() => formatDate(resource.value?.updateTime))

const specRows = computed(() => {
    const r = resource.value
    if (!r) return []
    return [
        ['格式', hasFile.value ? (r.fileType || 'pdf').toUpperCase() + ' · 站内可分页阅读' : '仅外部链接'],
        ['大小', formatSize(r.fileSize) || '——'],
        ['入库', stamp.value || '——'],
        ['来源', hasFile.value ? '站内文件（非实时对接）' : '外部链接（非实时对接）']
    ]
})

function load() {
    loading.value = true
    apiCampusLibraryDetail(route.params.id, data => {
        resource.value = data
        loading.value = false
    }, message => {
        loading.value = false
        ElMessage.warning(message)
        router.push('/index/library')
    })
}

function coverUrl(path) {
    if (!path) return ''
    if (/^https?:\/\//i.test(path)) return path
    const base = axios.defaults.baseURL || ''
    return path.startsWith('/images/') ? base + path : base + '/images' + path
}

function formatSize(bytes) {
    if (!bytes) return ''
    const mb = bytes / 1024 / 1024
    return mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`
}

function formatDate(value) {
    if (!value) return ''
    const d = new Date(value)
    if (Number.isNaN(d.getTime())) return ''
    const pad = n => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

function goList() {
    router.push('/index/library')
}

function openReader() {
    if (!hasFile.value) return
    router.push(`/read/${resource.value.id}`)
}

function openResource() {
    if (!resource.value?.url) {
        ElMessage.warning('该资源暂时没有阅读链接')
        return
    }
    window.open(resource.value.url, '_blank', 'noopener,noreferrer')
}

onMounted(load)
</script>

<template>
    <div class="arc-shell lib-detail-shell">
        <div class="arc-backdrop"></div>

        <div class="arc-page lib-detail">
            <div class="arc-back" @click="goList">
                <archive-icon name="chevron-left" :size="14"/>
                全部资源
            </div>

            <!-- 加载骨架 -->
            <div v-if="loading" class="lib-detail__grid">
                <div class="arc-skel lib-detail__sk-cover"></div>
                <div class="lib-detail__sk-body">
                    <i class="arc-skel" style="width:72px;height:9px"></i>
                    <i class="arc-skel" style="width:58%;height:26px;margin-top:12px"></i>
                    <i class="arc-skel" style="width:88%;height:11px;margin-top:16px"></i>
                    <i class="arc-skel" style="width:80%;height:11px;margin-top:8px"></i>
                    <i class="arc-skel" style="width:70%;height:11px;margin-top:8px"></i>
                </div>
            </div>

            <div v-else-if="!resource" class="arc-empty">资源不存在或已被删除</div>

            <template v-else>
                <div class="lib-detail__grid">
                    <!-- 左：书封（有图用图，没图画一张纸色+墨块的封面） -->
                    <div class="lib-detail__cover">
                        <img v-if="resource.cover" :src="coverUrl(resource.cover)" :alt="resource.title"/>
                        <div v-else class="lib-cover">
                            <span class="arc-code lib-cover__no">{{ coverNo }}</span>
                            <div class="lib-cover__body">
                                <h2 class="lib-cover__title">{{ resource.title }}</h2>
                                <p class="lib-cover__author">{{ resource.author || '佚名' }}</p>
                            </div>
                            <span class="arc-code lib-cover__code">{{ wkCode }}</span>
                        </div>
                    </div>

                    <!-- 右：编号 / 标题 / 元信息 / 简介 / 进度 / 操作 -->
                    <div class="lib-detail__info">
                        <archive-code :text="wkCode"/>
                        <h1 class="arc-h1 lib-detail__title">{{ resource.title }}</h1>

                        <div class="lib-detail__meta">
                            <span>{{ resource.author || '佚名' }}</span>
                            <i>·</i>
                            <span>{{ resource.category }}</span>
                            <template v-if="fileLine">
                                <i>·</i>
                                <span>{{ fileLine }}</span>
                            </template>
                            <template v-if="stamp">
                                <i>·</i>
                                <span>{{ stamp }} 入库</span>
                            </template>
                        </div>

                        <p class="lib-detail__desc">{{ resource.description || '暂无简介' }}</p>

                        <div v-if="progress" class="lib-detail__block">
                            <div class="arc-section__head">
                                <span class="arc-code">02 / PROGRESS</span>
                                <span class="arc-section__rule"/>
                                <span class="arc-section__dot"/>
                            </div>
                            <div class="lib-detail__prow">
                                <archive-code :text="`已读 ${progress.percent}%`"/>
                                <div class="arc-track">
                                    <i :style="{width: Math.min(100, Math.max(0, progress.percent)) + '%'}"/>
                                </div>
                                <archive-code :text="`P.${progress.page} / ${progress.totalPages}`"/>
                            </div>
                        </div>

                        <div class="lib-detail__actions">
                            <archive-button v-if="hasFile" variant="solid" @click="openReader">
                                {{ progress ? '继续阅读' : '在线阅读' }}
                            </archive-button>
                            <archive-button v-if="resource.url" variant="outline" @click="openResource">
                                外部链接
                                <archive-icon name="arrow-up-right" :size="13"/>
                            </archive-button>
                            <span v-if="!hasFile && !resource.url" class="arc-muted">暂未提供阅读文件或外链</span>
                        </div>
                    </div>
                </div>

                <!-- 第二行两栏：阅读说明 / 文件规格 -->
                <div class="lib-detail__cols">
                    <section>
                        <archive-section-head code="03 / NOTES" title="阅读说明"/>
                        <p class="lib-detail__note">
                            站内阅读支持分页、字号调节与目录跳转；翻页后进度自动保存，下次进来可从上一次的位置继续。
                        </p>
                        <p class="lib-detail__note">
                            没有站内文件的书目，可通过外部链接前往原站点查阅。
                        </p>
                    </section>
                    <section>
                        <archive-section-head code="04 / FILE" title="文件规格"/>
                        <dl class="arc-meta">
                            <div v-for="row in specRows" :key="row[0]">
                                <dt>{{ row[0] }}</dt>
                                <dd>{{ row[1] }}</dd>
                            </div>
                        </dl>
                    </section>
                </div>
            </template>
        </div>
    </div>
</template>

<style scoped>
.lib-detail {
    padding-top: 22px;
    padding-bottom: 40px;
}

/* ---- 顶部：书封 + 信息 ---- */
.lib-detail__grid {
    display: grid;
    grid-template-columns: 210px minmax(0, 1fr);
    gap: 30px;
    margin-top: 18px;
}

.lib-detail__cover {
    position: relative;
    aspect-ratio: 210 / 332;
    border-radius: var(--arc-r-cover);
    overflow: hidden;
    background: var(--arc-paper);
    box-shadow: 0 1px 3px rgba(24, 24, 24, .12);
}

.lib-detail__cover img {
    display: block;
    width: 100%;
    height: 100%;
    object-fit: cover;
}

/* 无封面时的「墨块书封」：编号在上、书名居中、底部一条纸色编号带 */
.lib-cover {
    display: flex;
    flex-direction: column;
    width: 100%;
    height: 100%;
    background: #1B1B1B;
    color: #F3EFE6;
}

.lib-cover__no {
    padding: 13px 14px 0;
    color: rgba(243, 239, 230, .52);
}

.lib-cover__body {
    flex: 1;
    display: flex;
    flex-direction: column;
    justify-content: center;
    padding: 0 16px 14px;
    min-height: 0;
}

.lib-cover__title {
    margin: 0;
    font-size: 20px;
    line-height: 1.34;
    font-weight: 700;
    letter-spacing: .2px;
    overflow-wrap: anywhere;
}

.lib-cover__author {
    margin: 10px 0 0;
    font-size: var(--arc-fs-note);
    line-height: 1.5;
    color: rgba(243, 239, 230, .62);
}

.lib-cover__code {
    display: block;
    padding: 5px 0 6px;
    text-align: center;
    background: var(--arc-surface);
    color: var(--arc-ink-3);
}

.lib-detail__info {
    min-width: 0;
    padding-top: 2px;
}

.lib-detail__title {
    margin: 4px 0 0;
    font-size: 26px;
    line-height: 1.24;
    letter-spacing: -.6px;
}

.lib-detail__meta {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 0;
    margin-top: 12px;
    font-size: var(--arc-fs-body);
    color: var(--arc-ink-2);
}

.lib-detail__meta i {
    padding: 0 7px;
    font-style: normal;
    color: var(--arc-ink-3);
}

.lib-detail__desc {
    margin: 14px 0 0;
    font-size: var(--arc-fs-body);
    line-height: 1.85;
    color: var(--arc-ink);
    /* 库里简介是纯文本，可能带换行；用 pre-line 保留段落但折叠多余空格，
       否则原作者录入的连续空格会在两端对齐时变成难看的空隙 */
    white-space: pre-line;
}

.lib-detail__block {
    margin-top: 18px;
}

/* 进度行：左编号 + 1px 墨线 + 右页码 */
.lib-detail__prow {
    display: flex;
    align-items: center;
    gap: 12px;
    margin-top: 12px;
}

.lib-detail__prow .arc-code:first-child {
    color: var(--arc-ink);
}

.lib-detail__actions {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 10px;
    margin-top: 22px;
}

/* ---- 第二行：说明 / 规格 ---- */
.lib-detail__cols {
    display: grid;
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
    gap: 48px;
    margin-top: 38px;
}

.lib-detail__note {
    margin: 0 0 6px;
    font-size: var(--arc-fs-note);
    line-height: 1.9;
    color: var(--arc-ink-2);
}

.lib-detail__cols .arc-meta {
    margin-top: 14px;
}

/* ---- 骨架 ---- */
.lib-detail__sk-cover {
    aspect-ratio: 210 / 332;
    border-radius: var(--arc-r-cover);
}

.lib-detail__sk-body {
    display: flex;
    flex-direction: column;
    padding-top: 2px;
}

.lib-detail__sk-body i {
    display: block;
}

/* ---- 窄屏兜底：单列，不横向滚动 ---- */
@media (max-width: 767px) {
    .lib-detail__grid {
        grid-template-columns: minmax(0, 1fr);
        gap: 20px;
    }

    .lib-detail__cover {
        width: 150px;
        margin-inline: auto;
    }

    .lib-detail__title {
        font-size: var(--arc-fs-title);
    }

    .lib-detail__cols {
        grid-template-columns: minmax(0, 1fr);
        gap: 30px;
        margin-top: 30px;
    }
}
</style>
