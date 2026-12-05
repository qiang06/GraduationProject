<!--
  最轻量的容器：只有背景色 + 圆角 + 内边距，没有边框也没有表头。
  适合已经在其它卡片内部的次级分组，避免边框套边框。
  与 Card.vue 的分工：Card 是「页面级」模块（带图标标题栏），LightCard 是「模块内」分组，
  两者叠用（Card 里再放 LightCard）时视觉层次才对；反过来嵌套会让边框重复出现。
  没有 <script> 块：不接 props、不发请求、不持状态，纯展示型插槽组件，因此也不需要在
  store / net 层注册任何东西，随用随引。
-->
<template>
    <!-- 单一根节点：圆角 + 内边距由 .light-card 统一给，调用方不用再自己写 padding -->
    <div class="light-card">
        <!-- 默认插槽：内容（文字、列表、表单片段）完全由父组件决定，本组件不预设任何排版 -->
        <slot/>
    </div>
</template>

<style scoped>
/* 唯一的卡片规则；scoped 保证不影响外部同名 class */
.light-card {
    /* 用主题变量，暗色模式下自动跟随 */
    background-color: var(--el-bg-color);
    /* 与 Card.vue 的 5px 保持一致，避免两种卡片圆角不同看着像两个设计体系 */
    border-radius: 5px;
    /* 内边距固定 10px：与 Card 的 padding 对齐，嵌套时内容不会错位 */
    padding: 10px;
}
</style>
