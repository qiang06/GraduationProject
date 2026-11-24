<!--
  最轻量的容器：只有背景色 + 圆角 + 内边距，没有边框也没有表头。
  适合已经在其它卡片内部的次级分组，避免边框套边框。
-->
<template>
    <div class="light-card">
        <slot/>
    </div>
</template>

<style scoped>
.light-card {
    /* 用主题变量，暗色模式下自动跟随 */
    background-color: var(--el-bg-color);
    border-radius: 5px;
    padding: 10px;
}
</style>
