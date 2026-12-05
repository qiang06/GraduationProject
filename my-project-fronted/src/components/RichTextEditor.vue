<!--
  富文本编辑器（Quill 2，经 @vueup/vue-quill 封装）。
  发帖、编辑帖子、论坛公告、教务通知都复用它；工具栏与图片上传行为统一在
  utils/quillSetup.js 里配置，这里只负责双向绑定和上传遮罩。

  约定：content-type 固定为 html —— 后端 ContentSanitizer 按 HTML 白名单过滤，
  若改成 delta 存进库会导致前端渲染与后端过滤都对不上。

  架构位置：受控组件（v-model:modelValue）。内部另存一份 inner 作为 Quill 真正绑定的值，
  两侧各一个 watcher 做桥接，并都做了「值相同就不动」的判断，防止互相触发形成死循环。
  为什么不能直接把 props 绑给 Quill：props 是只读的，Quill 写入会被 Vue 警告拦下，
  所以必须用可写副本。
  已知坑：图片走 Quill 2 内置的 uploader 模块（粘贴/拖拽/工具栏按钮同一条路径），
  不要再写 toolbar.handlers.image，也不要装 Quill 1 时代的 ImageExtend，否则一次粘贴会插两份（见 AGENTS.md 坑 35）。
  uploading 只是遮罩：它不会禁用提交按钮，父组件若要严格，需自己再判一次上传态。
-->
<script setup>
import {ref, watch} from 'vue'
import {QuillEditor} from '@vueup/vue-quill'
import '@vueup/vue-quill/dist/vue-quill.snow.css'
import {createImageUploader} from '@/utils/quillSetup'

/** 组件入参：正文、占位文案、编辑区高度，全部由父组件决定，本组件不持有任何业务状态 */
const props = defineProps({
    /** 正文 HTML，配合 v-model 使用 */
    modelValue: {type: String, default: ''},
    placeholder: {type: String, default: '请输入正文...'},
    /** 编辑区高度（px），只设外层，工具栏高度另算 */
    height: {type: Number, default: 260}
})

/** 唯一向外事件：v-model 的标准写法，父组件用 v-model 接收即可 */
const emit = defineEmits(['update:modelValue'])
// 内部副本：Quill 需要可写的 ref，不能直接绑 props
const inner = ref(props.modelValue || '')
// 图片上传中显示遮罩，避免用户重复点或提交到半张图
const uploading = ref(false)

// 外部改值（如打开编辑弹窗回填）→ 同步进来；先比对内容，防止自己触发自己造成死循环
watch(() => props.modelValue, value => {
    // 只有真正不同才写 inner：相等时赋值会让下面的 watch(inner) 再抛一次事件，来回抖动
    if ((value || '') !== inner.value) inner.value = value || ''
})

// 内部改值 → 向外抛 v-model 事件
watch(inner, value => {
    // 空值统一成空字符串，避免 Quill 给的 null/undefined 传到父组件的字符串字段里
    emit('update:modelValue', value || '')
})

/** 传给 QuillEditor 的 options；只初始化一次，后续不再变，所以是普通对象而不是 computed */
const editorOption = {
    modules: {
        // 工具栏按钮顺序即这里的顺序；image 按钮的行为由下面的 uploader 接管
        toolbar: {
            container: [
                // 行内格式：加粗、斜体、下划线、删除线，clean 是清除格式（坑：误点会丢掉整段样式）
                "bold", "italic", "underline", "strike", "clean",
                // 文字颜色与背景色，取 Quill 内置调色板（后端白名单保留了 style 里的 color/background）
                {color: []}, {'background': []},
                // 字号档位：small / 默认 / large / huge，false 表示「默认」这一项
                {size: ["small", false, "large", "huge"]},
                // 标题级别 1~6，false 是普通段落；后端白名单只放行 h1~h6 与 p
                {header: [1, 2, 3, 4, 5, 6, false]},
                // 列表（有序/无序）与对齐方式，对齐靠 class ql-align-*，后端需要放行 class 属性
                {list: "ordered"}, {list: "bullet"}, {align: []},
                // 引用块、代码块、超链接、图片；图片点下去走 uploader，不再弹 base64
                "blockquote", "code-block", "link", "image",
                // 缩进减一档/加一档
                {indent: '-1'}, {indent: '+1'}
            ]
        },
        // 图片缩放 / 显示尺寸（由 quillSetup 注册的 quill-image-resize 模块提供）
        imageResize: {
            // Resize 拖动手柄改尺寸，DisplaySize 显示当前像素尺寸标签
            modules: ['Resize', 'DisplaySize']
        },
        // 自定义上传：选图后直接传 /api/image/cache，成功则把返回的 URL 插进正文
        uploader: createImageUploader({
            // 上传开始就挂遮罩：粘贴/拖拽/按钮三条入口都会经过这里，所以不用在模板上逐处判断
            onStart: () => uploading.value = true,
            // 成功、失败、超 5MB 被跳过都会回调 onEnd，遮罩不会卡死
            onEnd: () => uploading.value = false
        })
    }
}
</script>

<template>
    <!-- v-loading 只锁视觉：遮罩挡住点击，避免上传未完成时用户又去点图片按钮插第二张 -->
    <div class="rich-editor" v-loading="uploading" element-loading-text="正在上传图片...">
        <!-- content-type 必须是 html：与后端 ContentSanitizer 的白名单过滤保持同一套语义 -->
        <quill-editor v-model:content="inner"
                      content-type="html"
                      :options="editorOption"
                      :style="{height: height + 'px'}"
                      :placeholder="placeholder"/>
    </div>
</template>

<style scoped>
/* 自绘边框（Quill 自带的是直角无边框），配合 overflow:hidden 让工具栏圆角不外溢 */
.rich-editor {
    border: 1px solid var(--el-border-color);
    border-radius: 5px;
    overflow: hidden;
}
</style>
