<!--
  评论 / 回复编辑抽屉（底部升起，桌面 820×420、16px 圆角，移动端 calc(100vw - 24px)）。
  - 顶部标题与「引用」预览由 props.quote 决定：有 quote 就是「回复 @某人」，否则「发表评论」。
  - 正文是 Quill HTML，提交前做两道校验：纯文本 ≤2000 字（TEXT_LIMIT）、HTML ≤20000 字符（HTML_LIMIT），
    与后端 CommentServiceImpl 的常量一一对应；只有图片没有文字也算有内容。
  - 图片走 utils/quillSetup.js 的 createImageUploader()（Quill 2 内置 uploader），
    粘贴 / 拖拽 / 工具栏按钮同一条路径，不要改回 ImageExtend（见 AGENTS.md 坑 35）。
  - 每次打开（props.show 变 true）都 resetEditor()，用 quill.setText('') 真清空（见坑 34）。
  为什么不复用发帖的 TopicEditor：评论只需要「一小块正文」，发帖还带标题、分类、extra 字段，
  拆成两个组件后抽屉尺寸、字数上限、提交接口都能各管各的，互不牵连。
  使用方：views/forum/TopicDetail.vue，通过 v-model 无法控制开合，必须用 :show + @close 显式通知。
-->
<script setup>
import {computed, nextTick, ref, watch} from "vue";
import {QuillEditor} from "@vueup/vue-quill";
import "@vueup/vue-quill/dist/vue-quill.snow.css";
import {ElMessage} from "element-plus";
import {apiForumCommentCreate} from "@/net/api";
import {createImageUploader} from "@/utils/quillSetup";

/**
 * 组件入参（全部由帖子详情页传入）。
 * tid 同时接受 String 与 Number：路由参数取出来的是字符串，父组件懒转换；
 * quote 为 null 表示「发表顶层评论」，非 null 时它的 id 会作为 quote 字段提交给后端算 root_id。
 */
const props = defineProps({
    show: Boolean,          // 抽屉开合，由父组件（帖子详情）控制
    tid: [String, Number],  // 所属帖子 id；提交前转 Number，路由参数里是字符串
    quote: Object           // 被回复的评论（直接父评论），null 表示发表顶层评论
})

// close：抽屉关闭；submitted：提交成功，父组件据此刷新评论列表
const emit = defineEmits(['close', 'submitted'])

/** Quill 的双向绑定值：content-type 为 html 时是 HTML 串，只作绑定用，算字数不能看它 */
const content = ref('')
/** 编辑器内部的真实 HTML（quill.root.innerHTML）：提交、判空、图片检测都读它，保证是最新内容 */
const htmlContent = ref('')
/** QuillEditor 组件实例；未 ready 时是 undefined，所有 getQuill() 调用都要先判空 */
const refEditor = ref()
const uploading = ref(false)   // 图片上传中，用来盖 v-loading
const submitting = ref(false)  // 提交中，防重复点击
const textLength = ref(0)      // 纯文本字数（限额 2000）
const htmlLength = ref(0)      // HTML 字符数（限额 20000）

// 与后端 CommentServiceImpl 的 MAX_TEXT_LENGTH / MAX_HTML_LENGTH 保持一致
/** 纯文本字数上限：与后端常量同值，前端只做即时提示，真正的拦断在后端 */
const TEXT_LIMIT = 2000
/** HTML 总长度上限：图片是 base64 或长 URL，字符数会比字数大一个数量级，所以要单独限 */
const HTML_LIMIT = 20000

// 只有图片没有文字的评论是允许的，所以判空要单独看一眼有没有 <img>
const hasImage = computed(() => /<img\s/i.test(htmlContent.value))

/** 引用预览：把父评论 HTML 剥成纯文本，压掉空白后取前 30 字，防止长评论把标题栏撑开 */
const quotePreview = computed(() => {
    // 没有父评论就不需要预览，直接给空串，模板里 v-if="quote" 也不会渲染这块
    if (!props.quote) return ''
    // 借一个游离 div 让浏览器解析 HTML：textContent 会自动丢掉标签，比手写正则剥标签可靠
    const div = document.createElement('div')
    // content 可能是 undefined（旧数据），兜底空串避免 innerHTML 赋成 "undefined"
    div.innerHTML = props.quote.content || ''
    // 把连续空白（含换行、富文本里的 &nbsp;）压成单个空格，否则预览里会出现大片空白
    const text = (div.textContent || '').replace(/\s+/g, ' ').trim()
    // 超过 30 字加省略号：标题栏是单行 nowrap，太长只会被 CSS 截断且看不到省略号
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
    // 取 Quill 实例；编辑器还没挂载时 refEditor 为空，用可选链避免报错
    const quill = refEditor.value?.getQuill()
    if (!quill) {
        // 未就绪：三个计数一律归零，否则会带着上一轮评论的字数显示
        textLength.value = 0
        htmlLength.value = 0
        htmlContent.value = ''
        return
    }
    // 字数按纯文本算并 trim：Quill 末尾常留一个换行，不 trim 会白多 1 个字
    textLength.value = quill.getText().trim().length
    // 取编辑器根节点的 innerHTML 作为提交内容；它是 Quill 唯一的权威输出
    htmlContent.value = quill.root.innerHTML
    // HTML 长度直接量字符数，与后端 20000 的判定口径一致
    htmlLength.value = htmlContent.value.length
}

/**
 * 清空编辑器。必须调 quill.setText('')：只改 content 这个 v-model 对空值无效，
 * @vueup/vue-quill 的 content watcher 会直接 return，Quill 里上一次的内容会留着（见坑 34）。
 * 放在 nextTick 里是因为抽屉刚打开时编辑器可能还没挂载/ready。
 */
function resetEditor() {
    // 先把绑定的 v-model 置空，避免重新挂载时把旧 HTML 灌回去
    content.value = ''
    // 等一帧让 el-drawer 的过渡与编辑器挂载完成，再操作 Quill 实例
    nextTick(() => {
        // 再次取实例：nextTick 之后才可能存在
        const quill = refEditor.value?.getQuill()
        if (quill) {
            // 真正清空文档；setText('') 是 Quill API，改 v-model 做不到这件事
            quill.setText('')
            // 顺手聚焦：抽屉打开就想打字，省一次点击
            quill.focus()
        }
        // 清空后必须重算，让底部计数回到 0 / 2000
        syncCounts()
    })
}

// 每次打开都当新的一次编辑：清空正文、重置字数，避免上一次评论残留
watch(() => props.show, (show) => {
    // 只在「打开」时重置；关闭时不动，否则会看到内容在收起动画里被清空
    if (show) resetEditor()
})

/**
 * 提交评论/回复。
 * 校验顺序：有没有内容 → 纯文本字数 → HTML 长度 → 是否正在提交（防重复）。
 * 前端校验只是为了即时提示，后端会再校验一遍上限与评论频率（3 秒一次）、禁言/封禁状态。
 */
function submit() {
    // 拿实例；理论上按钮只在抽屉里可点，但 ready 前仍可能是空，直接返回避免 TypeError
    const quill = refEditor.value?.getQuill()
    if (!quill) return
    // 以 Quill 的当前 HTML 为准，而不是 state 里可能滞后一帧的 htmlContent
    const html = quill.root.innerHTML
    // 纯文本用于判空与字数校验，trim 掉 Quill 自动补的尾部换行
    const text = quill.getText().trim()
    // HTML 里的空段落（<p><br></p>）getText 之后是空串，但插了图片的情况要放过
    if (!text && !/<img\s/i.test(html)) {
        // 既没文字也没图：提示后直接返回，不发请求（后端也会 400）
        ElMessage.warning('请先写点评论内容')
        return
    }
    if (text.length > TEXT_LIMIT) {
        // 超字数：带上当前字数，用户知道要删多少；不发请求
        ElMessage.warning(`评论最多 ${TEXT_LIMIT} 字，当前 ${text.length} 字`)
        return
    }
    if (html.length > HTML_LIMIT) {
        // 富文本总长度超限（常见原因是插图多或粘贴了带大量样式的网页）：提示改写方式而不是报具体字符数
        ElMessage.warning('评论内容过长（含格式与图片），请删减后重试')
        return
    }
    // 防重复：连点两次「发表」时第二次直接丢弃，避免同一句话发两条
    if (submitting.value) return
    // 置位后按钮进 loading 态，双击也点不动
    submitting.value = true
    // 请求体：tid 强转数字（路由参数是字符串），quote 传直接父评论 id
    apiForumCommentCreate({
        tid: Number(props.tid),
        // quote 传直接父评论的 id；后端据此算 root_id 并限制最多 10 层
        quote: props.quote ? props.quote.id : null,
        content: html
    }, () => {
        // 成功回调：先解除 loading，否则按钮一直转圈
        submitting.value = false
        // 回复与顶层评论的成功文案不同，用户能确认自己发的是哪一种
        ElMessage.success(props.quote ? '回复成功！' : '评论成功！')
        // 通知父组件刷新评论列表（父组件负责重新拉接口、关闭抽屉）
        emit('submitted')
    }, (message) => {
        // 业务错误由后端给文案（如「评论过于频繁，请稍后再试」），直接弹出来
        submitting.value = false
        // 用 warning 而不是 error：这类是用户可自行修正的提示，不是系统故障
        ElMessage.warning(message)
    })
}

// Quill 工具栏配置：与发帖编辑器、管理端富文本共用同一套按钮，方便用户迁移习惯
/** Quill 选项对象：modules 里三块分别是工具栏、图片缩放、图片上传 */
const editorOption = {
    modules: {
        /** 工具栏：与发帖/管理端保持同一顺序，用户不必重新找按钮 */
        toolbar: {
            /** 按钮列表；{ } 形式的是带下拉的分组（颜色、字号、标题、对齐、缩进） */
            container: [
                "bold", "italic", "underline", "strike", "clean",
                {color: []}, {'background': []},          // 颜色是下拉，方括号留空表示用 Quill 默认色板
                {size: ["small", false, "large", "huge"]},
                {header: [1, 2, 3, 4, 5, 6, false]},      // 这里的 false 对应下拉里的「正文」项
                {list: "ordered"}, {list: "bullet"}, {align: []},
                "blockquote", "code-block", "link", "image",
                {indent: '-1'}, {indent: '+1'}            // 缩进值必须是字符串，写数字会被忽略
            ]
        },
        // 点击已插入的图片可以拖手柄缩放
        imageResize: {
            /** 只开缩放手柄与尺寸标签，不开对齐/裁剪，评论里用不到那么复杂的操作 */
            modules: ['Resize', 'DisplaySize']
        },
        // 图片上传：Quill 2 内置 uploader，createImageUploader 负责上传 + 拼 /images 前缀
        uploader: createImageUploader({
            /** 上传开始：置 uploading，弹出 v-loading 遮罩并挡住重复提交 */
            onStart: () => uploading.value = true,
            /** 上传结束（成功或失败都会回调）：撤掉遮罩，否则界面会一直转圈 */
            onEnd: () => uploading.value = false
        })
    }
}
</script>

<template>
    <!-- 抽屉：direction=btt 从底部升起，size=420 是高度；class 传给 $attrs，供下面的 :global 选中 -->
    <el-drawer class="comment-editor-drawer"
               :model-value="show"
               direction="btt"
               size="420"
               :close-on-click-modal="false"
               @open="resetEditor"
               @close="emit('close')">
        <!-- 自定义表头：左侧标题 + 下方引用预览；用 header 插槽是因为默认表头放不下两行 -->
        <template #header>
            <!-- 标题区容器：line-height 1.5 让两行（标题 + 引用）不挤在一起 -->
            <div class="comment-editor-header">
                <!-- 标题文本：由 title 计算属性决定是「发表评论」还是「回复 @某人」 -->
                <div class="comment-editor-title">{{ title }}</div>
                <!-- 引用预览：只在回复时出现；已被 quotePreview 压成 30 字内的纯文本 -->
                <div v-if="quote" class="comment-quote">“{{ quotePreview }}”</div>
            </div>
        </template>
        <!-- 编辑区容器：v-loading 绑 uploading，图片上传期间盖遮罩，避免用户以为卡住 -->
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
        <!-- 底部栏：左计数右按钮，两端对齐 -->
        <div class="comment-editor-footer">
            <!-- 字数：超出上限时由 .over 变红（v-bind 对象语法），但不是硬拦，提交时才提示 -->
            <span :class="{over: textLength > TEXT_LIMIT}">
                {{ textLength }} / {{ TEXT_LIMIT }} 字
                <!-- HTML 长度快到上限（80%）时才提示，平时不打扰用户 -->
                <span v-if="htmlLength > HTML_LIMIT * 0.8" class="html-count">
                    （含格式 {{ htmlLength }} / {{ HTML_LIMIT }}）
                </span>
            </span>
            <!-- 发表按钮：loading 绑 submitting，请求未返回前既转圈又不可点，天然防重复 -->
            <el-button type="primary" :loading="submitting" @click="submit">发表</el-button>
        </div>
    </el-drawer>
</template>

<style lang="less" scoped>
/* 表头容器：只控制行高，字号交给下面两条更具体的规则 */
.comment-editor-header {
    /* 1.5 倍行高：中文标题 + 引用两行放得下，且不会太松 */
    line-height: 1.5;
}

/* 标题：15px 粗体，比引用预览明显一档 */
.comment-editor-title {
    /* 700 而不是 bold 关键字，避免被 Element Plus 的表头样式覆盖 */
    font-weight: 700;
    /* 15px：抽屉表头默认偏大，压到 15 才和 12px 的引用行拉开而不突兀 */
    font-size: 15px;
}

/* 引用预览行：灰色小字 + 单行省略，长评论不能把表头顶高 */
.comment-quote {
    /* 与标题之间只留 2px，视觉上属于标题的附属信息 */
    margin-top: 2px;
    /* 12px：辅助信息，弱于标题 */
    font-size: 12px;
    /* 次要文字色（主题变量），暗色模式下自动变浅灰 */
    color: var(--el-text-color-secondary);
    /* 三件套实现单行省略号：超出宽度就截断加「…」而不是换行 */
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

/* 编辑区容器：固定高度，内容超出直接裁掉，防止 Quill 把抽屉撑破 */
.comment-editor-box {
    /* 280px 给工具栏 + 230px 的正文区（正文高度在模板内联样式里写死） */
    height: 280px;
    /* hidden 是必须的：Quill 的 toolbar 与编辑区超出时会顶出抽屉的圆角 */
    overflow: hidden;
}

/* 底部栏：一左一右 */
.comment-editor-footer {
    /* flex 让字数与按钮在一行内两端对齐 */
    display: flex;
    /* 垂直居中，避免按钮比文字高出半行 */
    align-items: center;
    /* space-between 把按钮推到最右 */
    justify-content: space-between;
    /* 与编辑区留 6px，不贴在一起 */
    margin-top: 6px;
    /* 13px：计数文字比正文小一档，不抢注意力 */
    font-size: 13px;
    /* 次要文字色，与引用预览统一 */
    color: var(--el-text-color-secondary);
}

/* 超字数状态：只变色不拦输入，用户还能继续写并自己删 */
.comment-editor-footer .over {
    /* 危险色（红），是 Element Plus 的语义色，暗色模式下也够醒目 */
    color: var(--el-color-danger);
}

/* HTML 计数补充说明：比主计数再小 1px，强调它是次要指标 */
.html-count {
    /* 12px，与引用预览同档 */
    font-size: 12px;
}

/* el-drawer 的内容是 teleport 到 body 的，scoped 的 :deep(.el-drawer) 选不中，
   用传进 $attrs 的 class 走全局选择器。 */
:global(.el-drawer.comment-editor-drawer) {
    /* !important 是必要的：el-drawer 的行内 style 会按 size 改写宽度，不覆盖会被压回默认 */
    width: 820px !important;
    /* 窄屏兜底：小窗口下留 24px 边距，不会横向溢出 */
    max-width: calc(100vw - 24px);
    /* 高度固定 420：与设计稿一致，正文区由此固定 */
    height: 420px;
    /* left/right 0 + margin auto 让抽屉水平居中（btt 方向默认贴左） */
    left: 0;
    right: 0;
    /* 距底部 24px，悬浮感更强；同样要 !important 压过内联样式 */
    bottom: 24px !important;
    /* 配合 left/right 0 才能居中 */
    margin: 0 auto;
    /* 16px 大圆角：与论坛其它卡片的风格统一 */
    border-radius: 16px;
    /* 裁掉圆角外溢的工具栏背景 */
    overflow: hidden;
    /* 大范围柔和投影，强调它是浮层 */
    box-shadow: 0 16px 48px rgba(0, 0, 0, .24);
}

/* 抽屉 body 的内边距：比默认更紧凑，给编辑器腾高度 */
:global(.el-drawer.comment-editor-drawer .el-drawer__body) {
    /* 上 10 下 16 左右 16：上方紧接表头分隔线，所以上边距小 */
    padding: 10px 16px 16px;
}

/* 移动端（<=860px）适配：宽度交给视口，圆角与底部间距都收一点 */
@media (max-width: 860px) {
    :global(.el-drawer.comment-editor-drawer) {
        /* 满宽减 24px：左右各留 12px，符合手机端习惯 */
        width: calc(100vw - 24px) !important;
        /* 底部间距从 24 收到 12，小屏上更贴边、少浪费高度 */
        bottom: 12px !important;
        /* 圆角略减：小屏上 16px 显得太圆 */
        border-radius: 14px;
    }
}
</style>
