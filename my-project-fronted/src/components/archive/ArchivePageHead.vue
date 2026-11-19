<script setup>
/**
 * ArchivePageHead —— 页面头：黑色方块标记 + 大字标题 + 等宽副标题。
 *
 * mark 用单个汉字（阅 / 通 / 课），和侧栏菜单的名字呼应；
 * code 是页面级编号，例如 LIBRARY / READING ARCHIVE。
 */
defineProps({
    title: {type: String, required: true},
    code: {type: String, default: ''},
    mark: {type: String, default: '阅'}
})
</script>

<template>
    <div class="arc-pagehead">
        <div class="arc-pagehead__mark">{{ mark }}</div>
        <div class="arc-pagehead__body">
            <h1 class="arc-h1">{{ title }}</h1>
            <div v-if="code" class="arc-code arc-pagehead__code">{{ code }}</div>
            <slot/>
        </div>
    </div>
</template>
