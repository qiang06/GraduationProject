<!--
  ArchiveButton —— 档案册风格的按钮，三种形态：solid（墨块）/ outline（发丝描边）/ text（纯文字）。

  用原生 button 而不是 el-button：圆角必须是 2px、hover 只变背景色；
  el-button 的基础圆角是 4px 且带 transition 阴影，覆盖起来比重写还麻烦。
-->
<script setup>
defineProps({
    variant: {type: String, default: 'solid'}, // solid | outline | text
    disabled: {type: Boolean, default: false},
    type: {type: String, default: 'button'}
})

defineEmits(['click'])
</script>

<template>
    <button
        class="arc-btn"
        :class="`arc-btn--${variant}`"
        :type="type"
        :disabled="disabled"
        @click="$emit('click', $event)"
    >
        <slot/>
    </button>
</template>
