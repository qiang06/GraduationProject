<script setup>
/**
 * ArchiveSectionHead —— 分区头：`01 / CATALOG ——— ·` + 标题 + 一行说明。
 *
 * 一条发丝线撑满右侧，是整页「档案册」味道的主要来源，不要换成 el-divider
 * （el-divider 的线是 1px 实色并带 24px 上下边距，会把分区拉散）。
 */
defineProps({
    code: {type: String, default: ''},
    title: {type: String, required: true},
    subtitle: {type: String, default: ''}
})
</script>

<template>
    <div class="arc-section">
        <div class="arc-section__head">
            <span v-if="code" class="arc-code">{{ code }}</span>
            <span class="arc-section__rule"/>
            <span class="arc-section__dot"/>
        </div>
        <h3 class="arc-section__title">{{ title }}</h3>
        <div v-if="subtitle" class="arc-section__sub">{{ subtitle }}</div>
        <slot/>
    </div>
</template>
