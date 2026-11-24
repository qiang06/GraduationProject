<!--
  ArchivePager —— `‹ 01 / 02 ›`，两位数补零的等宽页码。

  只有上一页/下一页，没有页码方块：档案册在纸上是「翻页」而不是「跳页」，
  加一排数字方块立刻会变回后台表格的样子（也正好省掉 el-pagination 的 80KB）。
  组件自身不持有页码：page/totalPages 由父组件传入，点箭头只 emit('change', 目标页)，
  到首页/末页时箭头置为 disabled（不是隐藏）。
-->
<script setup>
import {computed} from 'vue'

const props = defineProps({
    page: {type: Number, default: 1},
    totalPages: {type: Number, default: 1}
})

const emit = defineEmits(['change'])

const total = computed(() => Math.max(1, props.totalPages || 1))
const pad = (n) => String(n).padStart(2, '0')

function go(target) {
    const next = Math.min(total.value, Math.max(1, target))
    if (next !== props.page) emit('change', next)
}
</script>

<template>
    <div class="arc-pager">
        <button class="arc-pager__arrow" :disabled="page <= 1" aria-label="上一页" @click="go(page - 1)">‹</button>
        <span>
            <span class="arc-pager__now">{{ pad(page) }}</span>
            <span class="arc-pager__all"> / {{ pad(total) }}</span>
        </span>
        <button class="arc-pager__arrow" :disabled="page >= total" aria-label="下一页" @click="go(page + 1)">›</button>
    </div>
</template>
