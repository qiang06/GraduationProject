<!--
  ArchiveBookRow —— 一行书目：WK 编号 | 标题 + 元信息 | 行尾箭头。

  三种行尾（和样张 01 一致）：
    →  有站内文件（PDF / EPUB），点进去是阅读器入口（详情页）
    ↗  只有外部链接
    ·  两样都没有 —— 整行降到 45% 透明度，但还是可点，进去看简介
  WK 编号与元信息文案统一由 utils/archive 的 archiveFileCode / archiveFileLine 生成，别在这里拼字符串。

  实现要点：整行用 div + role="link" 而不是 a 标签，因为这里没有真实 href —— 去向由父组件
  监听 open 事件后按 fileUrl / url 决定（站内阅读器 / 外链 / 详情页），用 div 才能既保住可访问性
  又不触发浏览器默认导航。组件内部零状态，箭头、置灰、已读百分比全部由 computed 从 props 派生，
  父级滚动列表反复重渲染也不会产生额外的响应式开销。样式只负责「主列可收缩」与强调色两件事，
  行高、栅格宽度都在 assets/styles/archive.css 的 .arc-row 里定义。
-->
<script setup>
import {computed} from 'vue'
import ArchiveCode from './ArchiveCode.vue'
import {archiveFileCode, archiveFileLine} from '@/utils/archive'

// props 逐字段声明类型：item 必填，progress 只给「继续阅读」那一行用，其余传 null
const props = defineProps({
    // 后端 LibraryResourceVO 原样透传，用到的字段：id / title / author / category / url / fileUrl / fileType
    item: {type: Object, required: true},
    /** 只有「继续阅读」那一本带进度，其余行为 null */
    progress: {type: Object, default: null}
})

// 只暴露 open 一个事件：组件自己不跳路由，把「去哪」的决定权留给列表页
const emit = defineEmits(['open'])

// 行首 WK 编号由工具函数统一生成，保证列表与详情页看到的是同一个编号
const code = computed(() => archiveFileCode(props.item.id))
// 元信息文案（作者 · 分类等）同样走工具函数，避免此处出现「作者为空剩半个分隔点」
const fileLine = computed(() => archiveFileLine(props.item))
// 上传过文件（fileUrl）或登记过类型（fileType）即视为可站内阅读，两者任一存在都算
const hasFile = computed(() => !!(props.item.fileUrl || props.item.fileType))
// 有外链时退化成「只能跳出去」的书目，箭头由它决定
const hasLink = computed(() => !!props.item.url)
/**
 * 已读百分比，只影响「继续阅读」那一行是否显示进度文案。
 * <p>后端 progress.percent 可能是字符串、null 或脏数据，所以先 Number 强转、再用 isFinite 兜底，
 * 最后 Math.min 夹到 100，防止脏数据把文案写成「已读 300%」。
 */
const readPercent = computed(() => {
    // 可选链 + Number：progress 为 null 时得到 NaN，统一落到下面的 0 分支
    const p = Number(props.progress?.percent)
    // 四舍五入后夹紧上界；非正数（含 0 与 NaN）一律当作「没有进度」，让模板整段不渲染
    return Number.isFinite(p) && p > 0 ? Math.min(100, Math.round(p)) : 0
})

// 行尾箭头是「能不能读」的唯一视觉线索，优先级：站内文件 > 外链 > 都没有
const arrow = computed(() => (hasFile.value ? '→' : hasLink.value ? '↗' : '·'))
// 两者都没有时整行降透明度；但不禁用点击 —— 进去还能看简介，这是产品上的刻意选择
const muted = computed(() => !hasFile.value && !hasLink.value)

/** 点击整行、Enter、空格三种触发统一收口到这里。 */
function open() {
    // 直接把 item 对象抛给父组件，父组件不必再按 id 回列表里查一遍
    emit('open', props.item)
}
</script>

<template>
    <!-- 整行可聚焦但内容不可选中：空格键必须 .prevent，否则会把整页往下滚一屏 -->
    <div
        class="arc-row"
        :class="{'arc-row--muted': muted}"
        role="link"
        tabindex="0"
        @click="open"
        @keydown.enter.prevent="open"
        @keydown.space.prevent="open"
    >
        <!-- 左侧 WK 编号列：宽度由 archive.css 固定，保证多行之间编号右边对齐 -->
        <div class="arc-row__code">
            <archive-code :text="code"/>
        </div>
        <!-- 中间主列：标题 + 元信息，flex 撑满剩余宽度（必须 min-width:0，见 style 段） -->
        <div class="arc-row__main">
            <!-- 标题为空时给「未命名资源」，避免出现整行只剩编号的诡异视觉 -->
            <div class="arc-row__title">{{ item.title || '未命名资源' }}</div>
            <!-- 元信息行：作者、分类、文件信息三段用间隔点串起来，缺失段由上层兜底文案补上 -->
            <div class="arc-row__meta">
                <span>{{ item.author || '佚名' }}</span><i>·</i>
                <span>{{ item.category || '其他' }}</span><i>·</i>
                <span>{{ fileLine }}</span>
                <template v-if="readPercent">
                    <i>·</i><span class="arc-row__read">已读 {{ readPercent }}%</span>
                </template>
            </div>
        </div>
        <!-- 右侧箭头列：固定 16px 且不参与收缩，是「这一行能不能读」的最终提示 -->
        <div class="arc-row__arrow">{{ arrow }}</div>
    </div>
</template>

<style scoped>
/* 行内主列必须能收缩，否则长标题会把 16px 的箭头列挤出去 */
.arc-row__main {
    /* flex 子项默认 min-width:auto，长标题会撑破容器；显式归零后才允许 ellipsis 生效 */
    min-width: 0;
}

/* 已读进度用墨色而不是绿色：整页只允许出现一种强调色 */
.arc-row__read {
    /* 与正文同色系，只靠字重区分，避免在档案风配色里插入一个突兀的彩色 */
    color: var(--arc-ink);
    /* 500 是中黑，比正文重一档又能保持单色印刷的观感 */
    font-weight: 500;
}
</style>
