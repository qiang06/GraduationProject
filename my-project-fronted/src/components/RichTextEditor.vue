<!--
  富文本编辑器（Quill 2，经 @vueup/vue-quill 封装）。
  发帖、编辑帖子、论坛公告、教务通知都复用它；工具栏与图片上传行为统一在
  utils/quillSetup.js 里配置，这里只负责双向绑定和上传遮罩。

  约定：content-type 固定为 html —— 后端 ContentSanitizer 按 HTML 白名单过滤，
  若改成 delta 存进库会导致前端渲染与后端过滤都对不上。
-->
<script setup>
import {ref, watch} from 'vue'
import {QuillEditor} from '@vueup/vue-quill'
import '@vueup/vue-quill/dist/vue-quill.snow.css'
import {createImageUploader} from '@/utils/quillSetup'

const props = defineProps({
    /** 正文 HTML，配合 v-model 使用 */
    modelValue: {type: String, default: ''},
    placeholder: {type: String, default: '请输入正文...'},
    /** 编辑区高度（px），只设外层，工具栏高度另算 */
    height: {type: Number, default: 260}
})

const emit = defineEmits(['update:modelValue'])
// 内部副本：Quill 需要可写的 ref，不能直接绑 props
const inner = ref(props.modelValue || '')
// 图片上传中显示遮罩，避免用户重复点或提交到半张图
const uploading = ref(false)

// 外部改值（如打开编辑弹窗回填）→ 同步进来；先比对内容，防止自己触发自己造成死循环
watch(() => props.modelValue, value => {
    if ((value || '') !== inner.value) inner.value = value || ''
})

// 内部改值 → 向外抛 v-model 事件
watch(inner, value => {
    emit('update:modelValue', value || '')
})

const editorOption = {
    modules: {
        // 工具栏按钮顺序即这里的顺序；image 按钮的行为由下面的 uploader 接管
        toolbar: {
            container: [
                "bold", "italic", "underline", "strike", "clean",
                {color: []}, {'background': []},
                {size: ["small", false, "large", "huge"]},
                {header: [1, 2, 3, 4, 5, 6, false]},
                {list: "ordered"}, {list: "bullet"}, {align: []},
                "blockquote", "code-block", "link", "image",
                {indent: '-1'}, {indent: '+1'}
            ]
        },
        // 图片缩放 / 显示尺寸（由 quillSetup 注册的 quill-image-resize 模块提供）
        imageResize: {
            modules: ['Resize', 'DisplaySize']
        },
        // 自定义上传：选图后直接传 /api/image/cache，成功则把返回的 URL 插进正文
        uploader: createImageUploader({
            onStart: () => uploading.value = true,
            onEnd: () => uploading.value = false
        })
    }
}
</script>

<template>
    <div class="rich-editor" v-loading="uploading" element-loading-text="正在上传图片...">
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
