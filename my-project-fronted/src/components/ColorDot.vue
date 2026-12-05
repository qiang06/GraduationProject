<!--
  分类颜色圆点（ColorDot）—— 帖子列表 / 编辑器 / 分类管理里的色标。

  颜色来自 db_topic_type.color，是人为维护的，不能假定一定合法：
  缺失或格式不对时回落到主题主色 var(--el-color-primary)，避免出现空心点或黑点。
  为什么必须校验：CSS 的 background 拿到非法值时会整条声明失效，圆点变成透明，
  在浅色卡片上等于「消失」，比显示成默认蓝色更难排查，所以在计算属性里先做格式判断。
  纯展示组件：不接事件、不发请求，颜色完全由 props 驱动。
-->
<script setup>
import {computed} from 'vue'
/** 组件入参：color 是数据库里的十六进制颜色串，size 是像素直径（默认 10px，列表里刚好与行高协调） */
const props = defineProps({
    /** 颜色的原始字符串，允许为空（新分类还没配色时就是空串） */
    color: {type: String, default: ''},
    /** 直径，单位 px；用 Number 而不是 String，避免调用方写 "10px" 这种混单位的写法 */
    size: {type: Number, default: 10}
})

/** 实际渲染用的颜色：只认 #rgb / #rrggbb 两种写法，其它一律回落到主题主色 */
const dotColor = computed(() => {
    // 先 trim 去掉数据库里可能带进来的空格，再兜底成空串，避免 null.trim() 抛错
    const value = (props.color || '').trim()
    // 白名单式正则：3 位简写与 6 位全写都允许，8 位带透明度的不认（Element Plus 变量体系里用不到）
    return /^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$/.test(value) ? value : 'var(--el-color-primary)'
})
</script>

<template>
    <!-- 用 span 而不是 i/div：圆点是行内元素，跟随文字基线排布，不会把行撑开 -->
    <span
        :style="{width: size + 'px', height: size + 'px', background: dotColor}"
        aria-hidden="true"
        class="color-dot"/>
</template>

<style scoped>
/* 圆形色标本体；尺寸与颜色都由上面的内联 style 覆盖，这里只放形状类属性 */
.color-dot {
    /* inline-block + flex:none：在 flex 容器（如列表标题行）里既参与排布又不会被压扁 */
    display: inline-block;
    flex: none;
    /* 正圆：宽高相等时 50% 就是圆，不需要固定尺寸 */
    border-radius: 50%;
    /* 与相邻文字的垂直中线对齐；用 middle 而不是 baseline，否则小圆点会贴着字底 */
    vertical-align: middle;
    /* 浅色圆点在白底上边界不清，加一圈极淡内描边 */
    box-shadow: inset 0 0 0 1px rgba(0, 0, 0, 0.08);
}
</style>
