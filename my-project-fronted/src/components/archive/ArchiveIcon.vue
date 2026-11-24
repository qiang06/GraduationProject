<!--
  ArchiveIcon —— 档案册的线稿图标，统一 24×24 viewBox、1.72 描边、圆头圆角。

  不引 iconfont / Element Plus 图标：档案风格要求「1.5px 细线 + 无填充」，
  el-icon 的图标语义偏后台管理，线宽也偏粗。这里只保留图书馆用得到的十几个，
  name 找不到时渲染空 svg（不报错），新增图标只需往 PATHS 里加一条 path 数组。
-->
<script setup>
import {computed} from 'vue'

const props = defineProps({
    name: {type: String, required: true},
    size: {type: [Number, String], default: 16},
    stroke: {type: [Number, String], default: 1.72}
})

// 每个图标都是 path 数组，d 属性直接给出，避免引入额外依赖
const PATHS = {
    search: ['M11 4.5a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13Z', 'M16 16l4.5 4.5'],
    'chevron-left': ['M15 5l-7 7 7 7'],
    'chevron-right': ['M9 5l7 7-7 7'],
    'arrow-up-right': ['M7 17L17 7', 'M8.5 7H17v8.5'],
    'arrow-right': ['M4 12h15', 'M13 6l6 6-6 6'],
    x: ['M6 6l12 12', 'M18 6L6 18'],
    'book-open': ['M12 6.5C10 5 7.5 4.6 4 4.8v13c3.5-.2 6 .2 8 1.7', 'M12 6.5c2-1.5 4.5-1.9 8-1.7v13c-3.5-.2-6 .2-8 1.7', 'M12 6.5v13'],
    list: ['M4 6.5h16', 'M4 12h16', 'M4 17.5h10'],
    expand: ['M9 4H4v5', 'M15 20h5v-5', 'M20 9V4h-5', 'M4 15v5h5'],
    shrink: ['M4 9h5V4', 'M20 15h-5v5', 'M15 4v5h5', 'M9 20v-5H4']
}

const paths = computed(() => PATHS[props.name] || [])
const px = computed(() => (typeof props.size === 'number' ? props.size + 'px' : props.size))
</script>

<template>
    <svg
        class="arc-icon"
        :width="px"
        :height="px"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        :stroke-width="stroke"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
        focusable="false"
    >
        <path v-for="(d, i) in paths" :key="i" :d="d"/>
    </svg>
</template>

<style scoped>
.arc-icon {
    display: block;
    flex: none;
}
</style>
