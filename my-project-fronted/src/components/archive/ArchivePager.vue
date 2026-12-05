<!--
  ArchivePager —— `‹ 01 / 02 ›`，两位数补零的等宽页码。

  只有上一页/下一页，没有页码方块：档案册在纸上是「翻页」而不是「跳页」，
  加一排数字方块立刻会变回后台表格的样子（也正好省掉 el-pagination 的 80KB）。
  组件自身不持有页码：page/totalPages 由父组件传入，点箭头只 emit('change', 目标页)，
  到首页/末页时箭头置为 disabled（不是隐藏）。

  受控组件的好处是页码只有一个真源：翻页后接口返回新的 totalPages 时，父组件直接改 props，
  这里不会出现「本地页码比总页数还大」的中间态。go() 里仍然做一次夹紧，
  因为父组件可能在请求途中把 totalPages 从 12 改成 3。
-->
<script setup>
import {computed} from 'vue'

// page 只用于判断首末页与显示；totalPages 可能为 0（空列表），所以下面还要兜底
const props = defineProps({
    // 当前页，从 1 开始（与后端 page 参数一致，不做 0 基换算）
    page: {type: Number, default: 1},
    // 总页数，空列表时后端给 0，这里默认 1 保证显示「01 / 01」
    totalPages: {type: Number, default: 1}
})

// 唯一的对外事件：目标页码。父组件负责真正发请求
const emit = defineEmits(['change'])

// 总页数下限夹到 1：totalPages 为 0 / null / undefined 时避免出现「01 / 00」这种页码
const total = computed(() => Math.max(1, props.totalPages || 1))
/** 两位数左补零，纯粹为等宽排版的「01 / 12」视觉统一，超过 99 页时自然变成三位，不做截断。 */
const pad = (n) => String(n).padStart(2, '0')

/**
 * 请求翻到某页。
 * <p>先夹到 [1, total] 再比较：父组件可能还没把新的 totalPages 传下来，
 * 直接 emit 会请求到不存在的页；与当前页相同则不 emit，避免点箭头时白发一次请求。
 */
function go(target) {
    // 先夹上下界，保证不会请求第 0 页或超出末页
    const next = Math.min(total.value, Math.max(1, target))
    // 页码没变就不通知父组件，省掉一次无意义的重复请求
    if (next !== props.page) emit('change', next)
}
</script>

<template>
    <!-- 整条翻页器靠 CSS 固定在列表底部；按钮含 aria-label，纯符号箭头对读屏不可读 -->
    <div class="arc-pager">
        <!-- 首页时 disabled（仍占位），避免箭头突然消失导致页码左右跳动 -->
        <button class="arc-pager__arrow" :disabled="page <= 1" aria-label="上一页" @click="go(page - 1)">‹</button>
        <span>
            <!-- 当前页加粗强调，补零保证两位宽度一致，翻页时数字不会左右位移 -->
            <span class="arc-pager__now">{{ pad(page) }}</span>
            <!-- 总页数用弱化色，视觉上退到「分母」位置 -->
            <span class="arc-pager__all"> / {{ pad(total) }}</span>
        </span>
        <!-- 末页时 disabled：total 已夹过下限，空列表也不会出现可点的下一页 -->
        <button class="arc-pager__arrow" :disabled="page >= total" aria-label="下一页" @click="go(page + 1)">›</button>
    </div>
</template>
