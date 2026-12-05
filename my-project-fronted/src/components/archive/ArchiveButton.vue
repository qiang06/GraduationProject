<!--
  ArchiveButton —— 档案册风格的按钮，三种形态：solid（墨块）/ outline（发丝描边）/ text（纯文字）。

  用原生 button 而不是 el-button：圆角必须是 2px、hover 只变背景色；
  el-button 的基础圆角是 4px 且带 transition 阴影，覆盖起来比重写还麻烦。

  本组件只做「形态 + 禁用 + 原生 type」的转发，不带 loading、不带图标插槽，
  视觉全部交给全局 archive.css 里的 .arc-btn / .arc-btn--xxx 两个类，组件内没有任何 scoped 样式。
  点击事件用 $emit 原样转发给父组件，不吞 event，父组件需要时可以自己 preventDefault。
-->
<script setup>
// 三件事全由 props 决定：形态类名、是否禁用、原生 type（默认 button，防止放在 form 里误触提交）
defineProps({
    // 形态，决定拼接哪个 arc-btn--* 类；默认实心墨块，是页面主操作
    variant: {type: String, default: 'solid'}, // solid | outline | text
    // 透传给原生 disabled：档案风按钮不做自己的禁用配色，靠 CSS :disabled 统一压灰
    disabled: {type: Boolean, default: false},
    // 原生 type，默认 button；父组件要当提交按钮时显式传 submit
    type: {type: String, default: 'button'}
})

// 只转发 click：这里不做节流/防抖，调用方要防重复提交得自己加 loading 标志
defineEmits(['click'])
</script>

<template>
    <!-- 类名用模板字符串拼接，保证 variant 传错值时退化成无形态的基础样式，而不是报错 -->
    <button
        class="arc-btn"
        :class="`arc-btn--${variant}`"
        :type="type"
        :disabled="disabled"
        @click="$emit('click', $event)"
    >
        <!-- 内容全部走默认插槽，组件不预设文案，方便放「继续阅读」这类会变长的文字 -->
        <slot/>
    </button>
</template>
