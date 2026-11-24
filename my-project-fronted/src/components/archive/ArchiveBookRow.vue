<!--
  ArchiveBookRow —— 一行书目：WK 编号 | 标题 + 元信息 | 行尾箭头。

  三种行尾（和样张 01 一致）：
    →  有站内文件（PDF / EPUB），点进去是阅读器入口（详情页）
    ↗  只有外部链接
    ·  两样都没有 —— 整行降到 45% 透明度，但还是可点，进去看简介
  WK 编号与元信息文案统一由 utils/archive 的 archiveFileCode / archiveFileLine 生成，别在这里拼字符串。
-->
<script setup>
import {computed} from 'vue'
import ArchiveCode from './ArchiveCode.vue'
import {archiveFileCode, archiveFileLine} from '@/utils/archive'

const props = defineProps({
    item: {type: Object, required: true},
    /** 只有「继续阅读」那一本带进度，其余行为 null */
    progress: {type: Object, default: null}
})

const emit = defineEmits(['open'])

const code = computed(() => archiveFileCode(props.item.id))
const fileLine = computed(() => archiveFileLine(props.item))
const hasFile = computed(() => !!(props.item.fileUrl || props.item.fileType))
const hasLink = computed(() => !!props.item.url)
const readPercent = computed(() => {
    const p = Number(props.progress?.percent)
    return Number.isFinite(p) && p > 0 ? Math.min(100, Math.round(p)) : 0
})

const arrow = computed(() => (hasFile.value ? '→' : hasLink.value ? '↗' : '·'))
const muted = computed(() => !hasFile.value && !hasLink.value)

function open() {
    emit('open', props.item)
}
</script>

<template>
    <div
        class="arc-row"
        :class="{'arc-row--muted': muted}"
        role="link"
        tabindex="0"
        @click="open"
        @keydown.enter.prevent="open"
        @keydown.space.prevent="open"
    >
        <div class="arc-row__code">
            <archive-code :text="code"/>
        </div>
        <div class="arc-row__main">
            <div class="arc-row__title">{{ item.title || '未命名资源' }}</div>
            <div class="arc-row__meta">
                <span>{{ item.author || '佚名' }}</span><i>·</i>
                <span>{{ item.category || '其他' }}</span><i>·</i>
                <span>{{ fileLine }}</span>
                <template v-if="readPercent">
                    <i>·</i><span class="arc-row__read">已读 {{ readPercent }}%</span>
                </template>
            </div>
        </div>
        <div class="arc-row__arrow">{{ arrow }}</div>
    </div>
</template>

<style scoped>
/* 行内主列必须能收缩，否则长标题会把 16px 的箭头列挤出去 */
.arc-row__main {
    min-width: 0;
}

/* 已读进度用墨色而不是绿色：整页只允许出现一种强调色 */
.arc-row__read {
    color: var(--arc-ink);
    font-weight: 500;
}
</style>
