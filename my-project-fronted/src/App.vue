<!--
  应用根组件：只做两件事 —— 暗色模式初始化 + 挂载路由出口。

  页面的整体骨架（侧边栏 / 顶栏）分别在 views/IndexView.vue 与 views/AdminView.vue 里，
  这里刻意保持极薄，避免登录页 / 注册页也被套上导航。

  在架构中的位置：main.js 里 createApp(App) 挂载它，所以它是所有路由组件的父级；
  这里不放任何业务请求，也不读用户信息（顶栏的用户名/头像由 IndexView、AdminView 各自拉）。
  坑：<router-view/> 没有加 :key，切路由时同组件会被复用（IndexView 对 TopicList 开了 keep-alive，
  四个分类路由共用同一实例就是这个原因），需要强制重建时得加 :key="$route.fullPath"。
-->
<script setup>
import {useDark, useToggle} from '@vueuse/core'
import zhCn from 'element-plus/es/locale/lang/zh-cn'

// 第一处：真正的暗色开关。给 <html> 加 class="dark"，Element Plus 的 css-vars 靠它切换主题；
// 具体是亮是暗由 @vueuse/core 记在 localStorage（key: vueuse-color-scheme）。
useDark({
    // 作用目标是根元素 <html>，而不是 #app：Element Plus 的暗色变量挂在 :root(.dark) 上
    selector: 'html',
    // 用 class 而不是 data 属性来标记主题，与 Element Plus 官方暗色方案保持一致
    attribute: 'class',
    // 暗色时加 class="dark"；亮色时显式加 class="light"，便于自己写的 CSS 用 .light 覆盖
    valueDark: 'dark',
    // 亮色值同样是显式类名，避免「没有 class」这种含糊状态
    valueLight: 'light'
})

// 第二处：仅注册 onChanged 回调，主题变化时会被触发。这里没有额外逻辑
// （useToggle(dark) 的返回值也没被使用），保留是为了兼容早期写法。
// 注意：useDark 是幂等的，第二次调用不会重复改 DOM，但会再注册一个 color-scheme 的监听；
// onChanged 拿到的 dark 是布尔值，useToggle(boolean) 会当场新建一个与组件无关的开关，属于无用副作用。
useDark({
    // 主题切换后的回调（系统偏好变化或手动切换都会走这里）
    onChanged(dark) {
        // 早期想在这里同步额外的 UI 状态，实际什么都没接；保留调用只为不破坏既有的执行顺序
        useToggle(dark)
    }
})
</script>

<template>
    <!-- el-config-provider 把 Element Plus 的语言包设成简体中文（分页、日期选择器等文案） -->
    <el-config-provider :locale="zhCn">
        <!-- 包一层普通块级 div 作为路由组件的容器：宽度撑满 #app、高度随内容自适应，
             页面自己的侧栏/顶栏布局由 IndexView、AdminView 在里面再实现 -->
        <div>
            <!-- 路由出口：登录页、帖子广场、管理端、阅读器都渲染在这里；/read/:id 是独立顶层路由，不套侧栏 -->
            <router-view/>
        </div>
    </el-config-provider>
</template>

<style scoped>

/* 故意留空：全局样式在 assets/styles/archive.css 与 index.html 里，这里不写任何规则，
   免得 scoped 的属性选择器作用到路由容器上、影响子组件里的样式覆盖 */
</style>
