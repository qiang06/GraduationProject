<!--
  游客区布局：左边整屏插图 + 左下角宣传文案，右边固定 400px 宽的白色卡片承载子路由
  （登录 / 注册 / 找回密码）。三个子页面共用这一层外壳，切换时保留同一张背景图。
-->
<template>
    <div style="width: 100vw;height: 100vh;overflow: hidden;display: flex">
        <!-- 左侧插图：flex:1 占满除右卡片外的全部宽度 -->
        <div style="flex: 1">
            <el-image fit="cover" src="https://raw.gitcode.com/qq_44112897/images/raw/master/comic/32.jpg"
                      style="width: 100%;height: 100%"/>
        </div>
        <!-- 叠加在插图上的标题：absolute 定位于左下角，加 text-shadow 保证在任意底图上可读 -->
        <div class="welcome-title">
            <div style="font-size: 30px;font-weight: bold">欢迎来到我们的学习平台</div>
            <div style="margin-top: 10px">在这里你可以学习如何使用Java，如何搭建网站，并且与Java之父密切交流。</div>
            <div style="margin-top: 5px">在这里你可以同性交友，因为都是男的，没有学Java的女生。</div>
        </div>
        <!-- 右侧表单区：子路由（登录/注册/找回）渲染在这里，out-in 淡入淡出让切换不突兀 -->
        <div class="right-card">
            <router-view v-slot="{ Component }">
                <transition mode="out-in" name="el-fade-in-linear">
                    <component :is="Component" style="height: 100%"/>
                </transition>
            </router-view>
        </div>
    </div>
</template>

<script setup>
// 纯布局外壳，无逻辑：所有交互都在三个子页面里
</script>

<style scoped>
/* 固定 400px 宽；z-index 让它盖在插图之上 */
.right-card {
    width: 400px;
    z-index: 1;
    background-color: var(--el-bg-color);
}

.welcome-title {
    position: absolute;
    bottom: 30px;
    left: 30px;
    color: white;
    text-shadow: 0 0 10px black;
}
</style>
