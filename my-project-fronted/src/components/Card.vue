<!--
  通用「带标题的卡片」容器。
  首页 / 侧栏的小模块统一用它套一层：标题左侧是图标，右侧是灰色说明文字，下方是插槽内容。
  不传 title 时连表头一起不渲染，退化成带边框的普通盒子。
  设计取舍：图标用 Object 类型的 props 接收 Element Plus 图标组件本身（不是字符串名字），
  调用方写 `:icon="Bell"` 即可，配合 <component :is> 动态渲染，省掉一层 name 到组件的映射表。
  坑：本组件不负责卡片间距，多个卡片纵向排列的时间距由父容器（flex/gap 或 margin）决定，
  这样同一组件在侧栏与主区域能用不同的间距。
-->
<script setup>
/**
 * 组件入参，全部可选：三个都没传时就是一个只有边框和内边距的盒子，
 * 这样父组件不必为了「只要一个边框」再写一份样式。
 */
defineProps({
    /** 标题左侧的 Element Plus 图标组件（对象形式，配合 <component :is>) */
    icon: Object,
    /** 卡片标题；为空则不显示表头 */
    title: String,
    /** 表头右侧的补充说明（如「共 12 条」） */
    desc: String
})
</script>

<template>
    <!-- 外层容器：边框 + 圆角 + 内边距全部由 .card 提供，宽度由父级决定（默认撑满） -->
    <div class="card">
        <!-- 表头整块受 title 控制：没标题就没必要留一条空的分隔线 -->
        <div v-if="title" class="card-header">
            <!-- 左侧：图标 + 标题，包在一个 div 里才能和右侧说明做两端对齐 -->
            <div>
                <!-- 图标：margin 让图标与文字之间留 3px，translate 下移 2px 修正图标字体与汉字的基线差 -->
                <el-icon style="margin-right: 3px;translate: 0 2px">
                    <!-- 动态组件：icon 为 undefined 时渲染成空注释节点，不会报错 -->
                    <component :is="icon"/>
                </el-icon>
                <!-- 标题文本：插值会自动转义，标题里不会有 HTML -->
                {{ title }}
            </div>
            <!-- 右侧灰色说明：desc 为空时这里渲染空 div，靠 .card-header 的最后一个子元素规则吃字号，不占额外高度 -->
            <div>{{ desc }}</div>
        </div>
        <!-- 默认插槽：卡片正文，行高/间距由使用方自己控制，组件不预设排版 -->
        <slot/>
    </div>
</template>

<style scoped>
/* 卡片本体：只给边框、圆角、底色与内边距，不做定位，方便被任意布局复用 */
.card {
    /* 5px 圆角：与 LightCard 保持一致 */
    border-radius: 5px;
    /* 边框走主题变量，暗色模式下自动变深灰，不会出现亮白线 */
    border: solid 1px var(--el-border-color);
    /* 底色用 el-bg-color 而不是 #fff，暗色模式下卡片才不是白块 */
    background-color: var(--el-bg-color);
    /* border-box：padding 与边框算进宽度，父级给的百分比宽度不会被撑破 */
    box-sizing: border-box;
    /* 最小高度兜底：内容为空（只有插槽未渲染）时也保留一条细边，否则会塌成 1px */
    min-height: 20px;
    /* 统一内边距，与表头的 5px 底边距叠加后视觉上刚好 */
    padding: 10px;
}

/* 表头：标题行 + 底部细分隔线；两端对齐靠子元素的 first/last-child 规则实现 */
.card-header {
    /* 分隔线：把标题与正文区分开 */
    border-bottom: solid 1px var(--el-border-color);
    /* 分隔线与正文内容之间留 5px，避免文字贴着线 */
    padding-bottom: 5px;
    /* 标题行与分隔线之间留 10px */
    margin-bottom: 10px;

    /* 左标题右说明的一行布局 */
    & > :first-child {
        /* 标题 18px + 粗体：比正文（14px 左右）明显一档，作为模块名的视觉锚点 */
        font-size: 18px;
        font-weight: bold;
    }

    & > :last-child {
        /* 右侧说明压到 13px，属于辅助信息，不应与标题抢注意力 */
        font-size: 13px;
        /* 灰色而非主题文字色：即使暗色模式也弱于标题；这里用关键字色是历史写法，保持不动 */
        color: grey;
    }
}
</style>
