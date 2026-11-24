<!--
  应用根组件：只做两件事 —— 暗色模式初始化 + 挂载路由出口。

  页面的整体骨架（侧边栏 / 顶栏）分别在 views/IndexView.vue 与 views/AdminView.vue 里，
  这里刻意保持极薄，避免登录页 / 注册页也被套上导航。
-->
<script setup>
import {useDark, useToggle} from '@vueuse/core'
import zhCn from 'element-plus/es/locale/lang/zh-cn'

// 第一处：真正的暗色开关。给 <html> 加 class="dark"，Element Plus 的 css-vars 靠它切换主题；
// 具体是亮是暗由 @vueuse/core 记在 localStorage（key: vueuse-color-scheme）。
useDark({
    selector: 'html',
    attribute: 'class',
    valueDark: 'dark',
    valueLight: 'light'
})

// 第二处：仅注册 onChanged 回调，主题变化时会被触发。这里没有额外逻辑
// （useToggle(dark) 的返回值也没被使用），保留是为了兼容早期写法。
useDark({
    onChanged(dark) {
        useToggle(dark)
    }
})
</script>

<template>
    <!-- el-config-provider 把 Element Plus 的语言包设成简体中文（分页、日期选择器等文案） -->
    <el-config-provider :locale="zhCn">
        <div>
            <router-view/>
        </div>
    </el-config-provider>
</template>

<style scoped>

</style>
