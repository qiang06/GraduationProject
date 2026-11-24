<!--
  评论 / 回复编辑抽屉（底部升起，桌面 820×420、16px 圆角，移动端 calc(100vw - 24px)）。
  - 顶部标题与「引用」预览由 props.quote 决定：有 quote 就是「回复 @某人」，否则「发表评论」。
  - 正文是 Quill HTML，提交前做两道校验：纯文本 ≤2000 字（TEXT_LIMIT）、HTML ≤20000 字符（HTML_LIMIT），
    与后端 CommentServiceImpl 的常量一一对应；只有图片没有文字也算有内容。
  - 图片走 utils/quillSetup.js 的 createImageUploader()（Quill 2 内置 uploader），
    粘贴 / 拖拽 / 工具栏按钮同一条路径，不要改回 ImageExtend（见 AGENTS.md 坑 35）。
  - 每次打开（props.show 变 true）都 resetEditor()，用 quill.setText('') 真清空（见坑 34）。
-->
<script setup>
import {computed, nextTick, ref, watch} from "vue";
import {QuillEditor} from "@vueup/vue-quill";
import "@vueup/vue-quill/dist/vue-quill.snow.css";
import {ElMessage} from "element-plus";
import {apiForumCommentCreate} from "@/net/api";
import {createImageUploader} from "@/utils/quillSetup";

const props = defineProps({
    show: Boolean,          // 抽屉开合，由父组件（帖子详情）控制
    tid: [String, Number],  // 所属帖子 id；提交前转 Number，路由参数里是字符串
    quote: Object           // 被回复的评论（直接父评论），null 表示发表顶层评论
})

// close：抽屉关闭；submitted：提交成功，父组件据此刷新评论列表
const emit = defineEmits(['close', 'submitted'])

const content = ref('')
const htmlContent = ref('')
const refEditor = ref()
const uploading = ref(false)   // 图片上传中，用来盖 v-loading
const submitting = ref(false)  // 提交中，防重复点击
const textLength = ref(0)      // 纯文本字数（限额 2000）
const htmlLength = ref(0)      // HTML 字符数（限额 20000）

// 与后端 CommentServiceImpl 的 MAX_TEXT_LENGTH / MAX_HTML_LENGTH 保持一致
const TEXT_LIMIT = 2000
const HTML_LIMIT = 20000

// 只有图片没有文字的评论是允许的，所以判空要单独看一眼有没有 <img>
const hasImage = computed(() => /<img\s/i.test(htmlContent.value))

/** 引用预览：把父评论 HTML 剥成纯文本，压掉空白后取前 30 字，防止长评论把标题栏撑开 */
const quotePreview = computed(() => {
    if (!props.quote) return ''
    const div = document.createElement('div')
    div.innerHTML = props.quote.content || ''
    const text = (div.textContent || '').replace(/\s+/g, ' ').trim()
    return text.length > 30 ? text.slice(0, 30) + '…' : text
})

/** 标题：回复时带上被回复者名字，匿名评论没有 username 就显示「匿名同学」 */
const title = computed(() => props.quote
    ? `回复 @${props.quote.username || '匿名同学'}`
    : '发表评论')

/**
 * 用 Quill 实例的真实内容同步字数与 HTML（v-model 的 content 抓到的是 Delta/HTML，
 * 算字数必须走 quill.getText()，否则标签会被算进字数里）。
 * 编辑器还没 ready 时把三个状态清零，避免显示上一次的残留。
 */
function syncCounts() {
    const quill = refEditor.value?.getQuill()
    if (!quill) {
        textLength.value = 0
        htmlLength.value = 0
        htmlContent.value = ''
        return
    }
    textLength.value = quill.getText().trim().length
    htmlContent.value = quill.root.innerHTML
    htmlLength.value = htmlContent.value.length
}

/**
 * 清空编辑器。必须调 quill.setText('')：只改 content 这个 v-model 对空值无效，
 * @vueup/vue-quill 的 content watcher 会直接 return，Quill 里上一次的内容会留着（见坑 34）。
 * 放在 nextTick 里是因为抽屉刚打开时编辑器可能还没挂载/ready。
 */
function resetEditor() {
    content.value = ''
    nextTick(() => {
        const quill = refEditor.value?.getQuill()
        if (quill) {
            quill.setText('')
            quill.focus()
        }
        syncCounts()
    })
}

// 每次打开都当新的一次编辑：清空正文、重置字数，避免上一次评论残留
watch(() => props.show, (show) => {
    if (show) resetEditor()
})

/**
 * 提交评论/回复。
 * 校验顺序：有没有内容 → 纯文本字数 → HTML 长度 → 是否正在提交（防重复）。
 * 前端校验只是为了即时提示，后端会再校验一遍上限与评论频率（3 秒一次）、禁言/封禁状态。
 */
function submit() {
    const quill = refEditor.value?.getQuill()
    if (!quill) return
    const html = quill.root.innerHTML
    const text = quill.getText().trim()
    // HTML 里的空段落（<p><br></p>）getText 之后是空串，但插了图片的情况要放过
    if (!text && !/<img\s/i.test(html)) {
        ElMessage.warning('请先写点评论内容')
        return
    }
    if (text.length > TEXT_LIMIT) {
        ElMessage.warning(`评论最多 ${TEXT_LIMIT} 字，当前 ${text.length} 字`)
        return
    }
    if (html.length > HTML_LIMIT) {
        ElMessage.warning('评论内容过长（含格式与图片），请删减后重试')
        return
    }
    if (submitting.value) return
    submitting.value = true
    apiForumCommentCreate({
        tid: Number(props.tid),
        // quote 传直接父评论的 id；后端据此算 root_id 并限制最多 10 层
        quote: props.quote ? props.quote.id : null,
        content: html
    }, () => {
        submitting.value = false
        ElMessage.success(props.quote ? '回复成功！' : '评论成功！')
        emit('submitted')
    }, (message) => {
        // 业务错误由后端给文案（如「评论过于频繁，请稍后再试」），直接弹出来
        submitting.value = false
        ElMessage.warning(message)
    })
}

// Quill 工具栏配置：与发帖编辑器、管理端富文本共用同一套按钮，方便用户迁移习惯
const editorOption = {
    modules: {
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
        // 点击已插入的图片可以拖手柄缩放
        imageResize: {
            modules: ['Resize', 'DisplaySize']
        },
        // 图片上传：Quill 2 内置 uploader，createImageUploader 负责上传 + 拼 /images 前缀
        uploader: createImageUploader({
            onStart: () => uploading.value = true,
            onEnd: () => uploading.value = false
        })
    }
}
</script>

<template>
    <el-drawer class="comment-editor-drawer"
               :model-value="show"
               direction="btt"
               size="420"
               :close-on-click-modal="false"
               @open="resetEditor"
               @close="emit('close')">
        <template #header>
            <div class="comment-editor-header">
                <div class="comment-editor-title">{{ title }}</div>
                <div v-if="quote" class="comment-quote">“{{ quotePreview }}”</div>
            </div>
        </template>
        <div class="comment-editor-box" v-loading="uploading" element-loading-text="正在上传图片...">
            <!-- @text-change 每次都重算字数与 HTML；@ready 补一次，首次打开就有正确计数 -->
            <quill-editor v-model:content="content"
                          content-type="html"
                          :options="editorOption"
                          ref="refEditor"
                          style="height: 230px"
                          @ready="syncCounts"
                          @text-change="syncCounts"
                          placeholder="友善发言，不要骂人；支持加粗、列表、链接和图片"/>
        </div>
        <div class="comment-editor-footer">
            <span :class="{over: textLength > TEXT_LIMIT}">
                {{ textLength }} / {{ TEXT_LIMIT }} 字
                <!-- HTML 长度快到上限（80%）时才提示，平时不打扰用户 -->
                <span v-if="htmlLength > HTML_LIMIT * 0.8" class="html-count">
                    （含格式 {{ htmlLength }} / {{ HTML_LIMIT }}）
                </span>
            </span>
            <el-button type="primary" :loading="submitting" @click="submit">发表</el-button>
        </div>
    </el-drawer>
</template>

<style lang="less" scoped>
.comment-editor-header {
    line-height: 1.5;
}

.comment-editor-title {
    font-weight: 700;
    font-size: 15px;
}

.comment-quote {
    margin-top: 2px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.comment-editor-box {
    height: 280px;
    overflow: hidden;
}

.comment-editor-footer {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-top: 6px;
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

.comment-editor-footer .over {
    color: var(--el-color-danger);
}

.html-count {
    font-size: 12px;
}

/* el-drawer 的内容是 teleport 到 body 的，scoped 的 :deep(.el-drawer) 选不中，
   用传进 $attrs 的 class 走全局选择器。 */
:global(.el-drawer.comment-editor-drawer) {
    width: 820px !important;
    max-width: calc(100vw - 24px);
    height: 420px;
    left: 0;
    right: 0;
    bottom: 24px !important;
    margin: 0 auto;
    border-radius: 16px;
    overflow: hidden;
    box-shadow: 0 16px 48px rgba(0, 0, 0, .24);
}

:global(.el-drawer.comment-editor-drawer .el-drawer__body) {
    padding: 10px 16px 16px;
}

@media (max-width: 860px) {
    :global(.el-drawer.comment-editor-drawer) {
        width: calc(100vw - 24px) !important;
        bottom: 12px !important;
        border-radius: 14px;
    }
}
</style>
