<!--
  ArchiveIcon —— 档案册的线稿图标，统一 24×24 viewBox、1.72 描边、圆头圆角。

  不引 iconfont / Element Plus 图标：档案风格要求「1.5px 细线 + 无填充」，
  el-icon 的图标语义偏后台管理，线宽也偏粗。这里只保留图书馆用得到的十几个，
  name 找不到时渲染空 svg（不报错），新增图标只需往 PATHS 里加一条 path 数组。

  实现细节：颜色一律 currentColor，所以图标自动跟随父级文字颜色（墨色 / 米白反色都能用）；
  尺寸只接受 number 或带单位的字符串 —— 传 number 时补 px，传 '1.2em' 这类相对单位则原样用，
  方便随字号缩放。aria-hidden + focusable="false" 让读屏和 IE 系旧引擎都跳过它，
  可访问性信息由外层按钮或链接的文案负责，图标本身不承担语义。
-->
<script setup>
import {computed} from 'vue'

// name 必填（找不到就空 svg）；size / stroke 允许数字或带单位字符串，避免调用方必须先换算 px
const props = defineProps({
    // 图标名，必须与 PATHS 的 key 完全一致（区分大小写，连字符要写全）
    name: {type: String, required: true},
    // 边长，数字按 px 处理，字符串原样透传（'1.2em' 之类可跟随字号）
    size: {type: [Number, String], default: 16},
    // 线宽，默认 1.72 是档案册统一规格，改这里会影响全站图标粗细
    stroke: {type: [Number, String], default: 1.72}
})

// 每个图标都是 path 数组，d 属性直接给出，避免引入额外依赖
const PATHS = {
    search: ['M11 4.5a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13Z', 'M16 16l4.5 4.5'],
    'chevron-left': ['M15 5l-7 7 7 7'],
    'chevron-right': ['M9 5l7 7-7 7'],
    // 指向与关闭：arrow-up-right 表示「跳到外链/新窗口」，arrow-right 是列表项的进入箭头；
    // x 只有两段对角线，缩到 13px 也不会糊成一团，所以目录浮层的关闭按钮直接用它
    'arrow-up-right': ['M7 17L17 7', 'M8.5 7H17v8.5'],
    'arrow-right': ['M4 12h15', 'M13 6l6 6-6 6'],
    x: ['M6 6l12 12', 'M18 6L6 18'],
    // 阅读区语义：book-open 用三段曲线画一本摊开的书（左右书页 + 中缝），list 的三条横线
    // 长度递减（16/16/10），暗示「一串条目」而不是等长的菜单栏，用作目录按钮
    'book-open': ['M12 6.5C10 5 7.5 4.6 4 4.8v13c3.5-.2 6 .2 8 1.7', 'M12 6.5c2-1.5 4.5-1.9 8-1.7v13c-3.5-.2-6 .2-8 1.7', 'M12 6.5v13'],
    list: ['M4 6.5h16', 'M4 12h16', 'M4 17.5h10'],
    // 全屏对：expand / shrink 的路径点互为镜像（内外两层折角各两点），切换时视觉重心不跳，
    // 所以阅读器顶栏那一枚按钮来回切换不会看到图标「抖」一下
    expand: ['M9 4H4v5', 'M15 20h5v-5', 'M20 9V4h-5', 'M4 15v5h5'],
    shrink: ['M4 9h5V4', 'M20 15h-5v5', 'M15 4v5h5', 'M9 20v-5H4']
}

// 名字拼错时返回空数组，模板 v-for 不渲染任何 path —— 得到一个占位大小的空白 svg，不抛异常
const paths = computed(() => PATHS[props.name] || [])
// 数字补 px、字符串直接用：这样调用方既能写 :size="18" 也能写 size="1.1em"
const px = computed(() => (typeof props.size === 'number' ? props.size + 'px' : props.size))
</script>

<template>
    <!-- stroke 用 currentColor：图标颜色永远跟随父级文字色，不必为反色场景单独传参 -->
    <svg
        class="arc-icon"
        :width="px"
        :height="px"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        :stroke-width="stroke"
        stroke-linecap="round"
        stroke-linejoin="round"
        aria-hidden="true"
        focusable="false"
    >
        <!-- key 用下标即可：PATHS 是常量表，同一图标内 path 顺序不会变化 -->
        <path v-for="(d, i) in paths" :key="i" :d="d"/>
    </svg>
</template>

<style scoped>
/* display:block 消掉 inline svg 基线留出的 4px 空白，否则图标在按钮里会偏上；
   flex:none 保证图标在 flex 行内不被压缩变形（按钮文字变长时最先牺牲的就是它） */
.arc-icon {
    display: block;
    flex: none;
}
</style>
