<!--
  ArchiveSectionHead —— 分区头：`01 / CATALOG ——— ·` + 标题 + 一行说明。

  一条发丝线撑满右侧，是整页「档案册」味道的主要来源，不要换成 el-divider
  （el-divider 的线是 1px 实色并带 24px 上下边距，会把分区拉散）。

  三行都是可选的（除标题）：code 是分区序号，subtitle 是那行灰色小字说明，
  默认插槽留给分区自己的右上角操作（比如「共 7 门」或排序按钮）。
  注意标题用的是 h3，层级在 ArchivePageHead 的 h1 之下，页面里不要再拿它当主标题。
-->
<script setup>
// 纯展示：只接收文案，不发请求、不抛事件，也没有任何状态
defineProps({
    // 分区序号，如 '01 / CATALOG'；空串时整段序号 + 发丝线一起不渲染
    code: {type: String, default: ''},
    // 分区标题，必填 —— 分区头没有标题就失去存在意义
    title: {type: String, required: true},
    // 灰色小字说明，空串时不占位（不渲染那一行 div）
    subtitle: {type: String, default: ''}
})
</script>

<template>
    <div class="arc-section">
        <!-- 序号行：等宽编号 + 右侧撑满的发丝线 + 线尾圆点，三者拼出「档案分隔条」 -->
        <div class="arc-section__head">
            <!-- 没传 code 时只留线和点，仍然是合法的分隔条视觉 -->
            <span v-if="code" class="arc-code">{{ code }}</span>
            <!-- 空的 span 靠 CSS 的 flex:1 + border-top 画线，不引入图片或伪元素 -->
            <span class="arc-section__rule"/>
            <!-- 线尾圆点，收住发丝线，避免它在右边距外「漏出去」 -->
            <span class="arc-section__dot"/>
        </div>
        <!-- h3 层级：挂在页面 h1 之下，分区之间并列 -->
        <h3 class="arc-section__title">{{ title }}</h3>
        <!-- 说明行为空时整行不渲染，避免留一条空 div 制造多余间距 -->
        <div v-if="subtitle" class="arc-section__sub">{{ subtitle }}</div>
        <!-- 插槽用于分区自己的右侧操作或额外说明 -->
        <slot/>
    </div>
</template>
