<!--
  游客区布局：左边整屏插图 + 左下角宣传文案，右边固定 400px 宽的白色卡片承载子路由
  （登录 / 注册 / 找回密码）。三个子页面共用这一层外壳，切换时保留同一张背景图。
  补充：本组件是纯布局壳，<script setup> 里没有任何逻辑——所有表单、校验、请求都在
  LoginPage / RegisterPage / ForgetPage 三个子页面里，改登录流程不要去改这个文件。
  坑：.welcome-title 用了 position:absolute，但外层 div 没有 position:relative，
  所以它是相对最近的有定位祖先（缺失时即初始包含块）定位的；一旦给外层加 relative，
  文案会改为相对外层定位，左下角的偏移量需要重新调。
-->
<template>
    <!-- 外层铺满视口并隐藏溢出：插图按 cover 裁切，不需要滚动条 -->
    <div style="width: 100vw;height: 100vh;overflow: hidden;display: flex">
        <!-- 左侧插图：flex:1 占满除右卡片外的全部宽度 -->
        <div style="flex: 1">
            <!-- fit=cover 保证任意窗口比例下都铺满不留白；图片走外链，断网时左侧会空白（不影响登录） -->
            <el-image fit="cover" src="https://raw.gitcode.com/qq_44112897/images/raw/master/comic/32.jpg"
                      style="width: 100%;height: 100%"/>
        </div>
        <!-- 叠加在插图上的标题：absolute 定位于左下角，加 text-shadow 保证在任意底图上可读 -->
        <div class="welcome-title">
            <!-- 主标题：30px 加粗，是整屏唯一的视觉焦点 -->
            <div style="font-size: 30px;font-weight: bold">欢迎来到我们的学习平台</div>
            <!-- 副文案一：说明平台用途，只用 inline style 排版（本页不引额外样式文件） -->
            <div style="margin-top: 10px">在这里你可以学习如何使用Java，如何搭建网站，并且与Java之父密切交流。</div>
            <!-- 副文案二：毕业设计时期的调侃文案，纯装饰，删掉不影响任何功能 -->
            <div style="margin-top: 5px">在这里你可以同性交友，因为都是男的，没有学Java的女生。</div>
        </div>
        <!-- 右侧表单区：子路由（登录/注册/找回）渲染在这里，out-in 淡入淡出让切换不突兀 -->
        <div class="right-card">
            <!-- 拿到当前匹配的子组件，交给 transition 过渡；这里不给 :key，同类组件切换保留实例 -->
            <router-view v-slot="{ Component }">
                <!-- 这里原来写的是 mode="out-in"，2026-12-05 实测会让登录→注册直接白屏：
                     out-in 要等旧表单的 leave 走完才挂载新表单，而这个 leave 在路由换组件时收不到结束信号，
                     新组件永远不被插入（内容区只剩一个空注释），只能 F5。去掉 mode，进出同时进行。 -->
                <transition name="el-fade-in-linear">
                    <!-- height:100% 让子页面能撑满 400px 宽的右侧卡片，垂直居中才好算 -->
                    <component :is="Component" style="height: 100%"/>
                </transition>
            </router-view>
        </div>
    </div>
</template>

<script setup>
// 纯布局外壳，无逻辑：所有交互都在三个子页面里
// （因此这里也不 import 任何接口或状态，保持外壳零依赖，避免登录失败时错误栈指向本文件）
</script>

<style scoped>
/* 固定 400px 宽；z-index 让它盖在插图之上 */
.right-card {
    /* 固定宽度而不按比例：表单元素在窄屏下会挤变形，宁可小窗口时插图被压窄 */
    width: 400px;
    /* 抬高一层，防止插图的裁切区域意外盖住表单 */
    z-index: 1;
    /* 用主题背景色而非写死白色，深色模式下卡片自动变深 */
    background-color: var(--el-bg-color);
}

/* 左下角宣传文案：绝对定位贴在插图区的左下角 */
.welcome-title {
    /* 绝对定位，脱离文档流，不参与左右两栏的 flex 计算 */
    position: absolute;
    /* 距底部 30px，和距左 30px 对称，视觉上不贴边 */
    bottom: 30px;
    /* 距左边 30px */
    left: 30px;
    /* 白字：插图多为深色画面，白字对比度最高 */
    color: white;
    /* 描边式阴影而不是 text-shadow 模糊：底图明亮处也能看清文字（本题坑见顶部说明） */
    text-shadow: 0 0 10px black;
}
</style>
