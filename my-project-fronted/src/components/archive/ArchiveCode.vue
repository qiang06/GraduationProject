<!--
  ArchiveCode —— 等宽编号文字（WK-00014、01 / CATALOG、P.142 / 386）。

  档案风格里所有「编号」都用它，保证跨页面字距和大小一致；
  inverse=true 时变成墨底米白字的标签（封面编号带 / 行内强调）。

  设计上刻意只接受字符串/数字两种类型：编号本身不需要富文本，传对象会渲染成
  [object Object]，在列表里非常难排查，所以 props 用类型校验把问题挡在开发期。
  默认插槽优先于 text —— 需要给编号套一层强调标签时可以用插槽，同时保留 text 作为兜底。
-->
<script setup>
// 两个 props 都极简：显示内容 + 是否反色。没有字号/字重参数，字号统一由 CSS 决定，避免各页面自己调各不相同
defineProps({
    // 编号文本，允许数字（比如 archiveFileCode 之外直接传 id 的场景），默认空串不报错
    text: {type: [String, Number], default: ''},
    // true 时走 arc-code--inverse（墨底米白），用于封面编号带这类需要强对比的位置
    inverse: {type: Boolean, default: false}
})
</script>

<template>
    <!-- 两个类同时存在：基础等宽字号 + 可选的反色变体 -->
    <span class="arc-code" :class="{'arc-code--inverse': inverse}">
        <!-- 插槽有内容就用插槽，没有才回落 text，所以 text 永远是可选的 -->
        <slot>{{ text }}</slot>
    </span>
</template>
