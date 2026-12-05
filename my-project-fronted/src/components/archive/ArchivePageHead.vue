<!--
  ArchivePageHead —— 页面头：黑色方块标记 + 大字标题 + 等宽副标题。

  mark 用单个汉字（阅 / 通 / 课），和侧栏菜单的名字呼应；
  code 是页面级编号，例如 LIBRARY / READING ARCHIVE。

  约定：一个页面只允许出现一个它（内部用了 h1），标题层级不会再往上叠加；
  副标题 code 为空时整行不渲染，所以像「在线阅读」这种不需要编号的页面直接不传即可。
  默认插槽放在标题块最下方，用来塞筛选行或说明文案，保证它们与标题同列对齐，
  不要在外面自己再套一层容器，否则左边距会和方块标记错开。
-->
<script setup>
// 三个 props 都是纯展示文案，组件无状态、不发请求、不触发事件
defineProps({
    // 页面主标题，必填（h1 内容为空会让页面失去可访问性主标题）
    title: {type: String, required: true},
    // 等宽副标题编号，默认空串 = 不渲染这一行
    code: {type: String, default: ''},
    // 左侧墨块的单字标记，默认「阅」，与侧栏「在线图书馆」菜单呼应
    mark: {type: String, default: '阅'}
})
</script>

<template>
    <!-- 外层只负责横排：方块 + 右列标题块 -->
    <div class="arc-pagehead">
        <!-- 墨块标记：纯装饰，不承担语义，所以是 div 而不是标题 -->
        <div class="arc-pagehead__mark">{{ mark }}</div>
        <div class="arc-pagehead__body">
            <!-- 全页唯一的 h1，标题层级从这里开始往下排 -->
            <h1 class="arc-h1">{{ title }}</h1>
            <!-- code 为空时整行不渲染，避免留一条空的等宽行破坏间距 -->
            <div v-if="code" class="arc-code arc-pagehead__code">{{ code }}</div>
            <!-- 插槽用于页面自己的筛选栏/说明文字，留在同一列里对齐 -->
            <slot/>
        </div>
    </div>
</template>
