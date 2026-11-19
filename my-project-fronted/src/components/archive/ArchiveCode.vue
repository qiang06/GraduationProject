<script setup>
/**
 * ArchiveCode —— 等宽编号文字（WK-00014、01 / CATALOG、P.142 / 386）。
 *
 * 档案风格里所有「编号」都用它，保证跨页面字距和大小一致；
 * inverse=true 时变成墨底米白字的标签（封面编号带 / 行内强调）。
 */
defineProps({
    text: {type: [String, Number], default: ''},
    inverse: {type: Boolean, default: false}
})
</script>

<template>
    <span class="arc-code" :class="{'arc-code--inverse': inverse}">
        <slot>{{ text }}</slot>
    </span>
</template>
