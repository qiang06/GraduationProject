<!--
  单条评论节点（递归组件）：自身内容 + 子回复树。
  后端 /api/forum/comments 返回的是「顶层评论分页 + 各自的 replies 嵌套树」（见 AGENTS.md 坑 20），
  所以这里用 <comment-item> 自引用把 replies 继续渲染下去，depth 每层 +1。
  - 缩进：最多视觉 3 层，第 4 层起不再缩进，只用「回复 @xxx」表示层级（坑 4）。
  - 删除权限：评论作者本人或楼主（topic.uid）都能删，最终以后端判定为准。
  - 正文是后端 sanitize 过的 HTML，直接 v-html；新评论的样式规则在下面 .rich-text 里。

  额外几点实现约束（改动前先读）：
  - 组件在自己的模板里引用自己，靠的是 <script setup> 的隐式自引用 + 文件名 CommentItem，
    文件名一旦改掉递归就断，所以别重命名这个文件。
  - 不给 v-html 的内容做二次过滤：后端 ContentSanitizer 已按白名单剥过 script/onerror/javascript:，
    前端再滤一遍既重复又容易把合法的富文本标签吃掉。
  - 事件不在这里处理业务：只 emit 上去，由 TopicDetail 统一弹回复抽屉 / 弹确认框，
    这样递归层级再深也只有一个请求入口，不会出现「子组件各自调接口」的重复提交。
-->
<script setup>
import {computed} from "vue";
import axios from "axios";
import {useStore} from "@/store";

/**
 * 组件入参。comment 是必填的当前节点（含 replies），其余三个都是「往下传」的上下文：
 * topic 用于判定楼主、locked 用户帖子被锁后隐藏回复按钮、depth 只影响缩进与头像大小。
 */
const props = defineProps({
    comment: {type: Object, required: true},  // 当前评论节点（含 replies 子节点）
    depth: {type: Number, default: 1},        // 层级，从 1 开始；只在缩进与头像尺寸上有意义
    topic: Object,                            // 所属帖子，用于判断「我是不是楼主」
    locked: Boolean                           // 帖子被锁定时不显示「回复」（后端也会拒绝）
})

// reply：请求父组件打开回复抽屉并带上当前评论；delete：请求删除该评论
const emit = defineEmits(['reply', 'delete'])
/** 全局状态：这里只用到 store.user（当前登录用户），用来判 作者本人 / 楼主 */
const store = useStore()

// 视觉缩进最多 3 层：根 0，第 2 层 16px，第 3 层再 16px，第 4 层起不再增加。
// 不能用 depth*16 直接算，因为节点是嵌套的，margin 会逐层累加。
const indent = computed(() => props.depth > 1 && props.depth <= 3 ? 16 : 0)
/** 能不能删：评论作者本人，或者帖子的楼主（后端 CommentServiceImpl 会再校验一次） */
const canDelete = computed(() => {
    // 未登录（store.user 为空）或节点异常时直接不可删，避免下面取 id 报错
    if (!store.user || !props.comment) return false
    // 作者本人可删；楼主对任意楼层都有管理权（匿名帖里楼主自己的评论也认得出来）
    return store.user.id === props.comment.uid
        // 楼主判定要有 topic：列表/通知里可能只传了评论没传帖子，这时退化成「只能删自己的」
        || (props.topic && store.user.id === props.topic.uid)
})
/** 只有「不是直接回复楼主」的回复才显示「回复 @xxx」这行提示 */
const showReplyTo = computed(() => !!props.comment.quote && !!props.comment.replyToUsername)

/** 头像：库里存的是 MinIO 相对路径（如 /avatar/xxx.png），要拼上后端地址 + /images 才能访问 */
function avatarUrl(user) {
    // 没上传过头像就返回空串，交给 el-avatar 显示下面插槽里的首字母占位
    return user?.avatar ? axios.defaults.baseURL + '/images' + user.avatar : ''
}

/** 时间格式化：后端返回 ISO 字符串，这里只显示到分钟，不引 dayjs */
function formatTime(time) {
    // 空时间（旧数据或字段缺失）返回空串，模板里就不会出现「Invalid Date」
    if (!time) return ''
    // 直接用 Date 解析 ISO 串；不引 dayjs 是为了少一个依赖，格式也只有这一处要求
    const d = new Date(time)
    // 补零工具：月/日/时/分都固定两位，避免 2025-1-2 这种不齐的宽度
    const pad = (n) => String(n).padStart(2, '0')
    // 月从 0 开始所以 +1；只到分钟，秒对评论场景没有意义
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}
</script>

<template>
    <!-- 节点根：margin-left 由 indent 决定，第 4 层起为 0（嵌套结构里再缩会挤成一条竖线） -->
    <div class="comment-node" :style="{marginLeft: indent + 'px'}">
        <!-- 一行评论的主体：头像 + 右侧内容，flex 布局在 .comment-body 里 -->
        <div class="comment-body">
            <!-- 头像列：固定宽度，不参与伸缩（flex:none），否则长昵称会把它挤小 -->
            <div class="comment-avatar">
                <!-- 层级越深头像越小（26 vs 32），视觉上把「回复」压成次要信息 -->
                <el-avatar :size="depth > 1 ? 26 : 32" :src="avatarUrl(comment)">
                    <!-- 没有头像图时 el-avatar 显示这段插槽：昵称首字符兜底，比空白圆圈好认 -->
                    {{ comment.username?.charAt(0) }}
                </el-avatar>
            </div>
            <!-- 内容列：flex:1 + min-width:0，长英文/长链接才不会把整行撑出横向滚动 -->
            <div class="comment-main">
                <!-- 头部：昵称 + 时间，水平排列 10px 间距 -->
                <div class="comment-header">
                    <!-- 昵称：匿名帖里后端已把别人的 uid/昵称替换成「匿名同学」，这里不用管 -->
                    <span class="comment-author">{{ comment.username }}</span>
                    <!-- 时间：格式化成到分钟，紧跟在昵称右侧 -->
                    <span class="comment-time">{{ formatTime(comment.time) }}</span>
                </div>
                <!-- 「回复 @某人」提示：只在有 quote 且有被回复者昵称时出现，用来补足缩进上限之后的层级信息 -->
                <div v-if="showReplyTo" class="reply-to">回复 @{{ comment.replyToUsername }}</div>
                <!-- 后端已用 ContentSanitizer 白名单过滤，这里可以放心 v-html；样式见下方 .rich-text -->
                <div class="comment-text rich-text" v-html="comment.content"></div>
                <!-- 操作栏：回复 / 删除都在这一行，间距 14px；按钮是 span 而非 el-button，避免评论区长出一排按钮 -->
                <div class="comment-actions">
                    <!-- 回复：locked（帖子被锁）时不渲染；事件带上整条 comment，父组件要用它的 id 与昵称 -->
                    <span v-if="!locked" class="comment-action-btn" @click="emit('reply', comment)">回复</span>
                    <!-- 删除：只有作者本人/楼主可见；只传 id，父组件负责弹确认框再调接口 -->
                    <span v-if="canDelete" class="comment-action-btn danger" @click="emit('delete', comment.id)">删除</span>
                </div>
            </div>
        </div>

        <!-- 递归渲染子回复：reply / delete 事件逐层往上冒，最终由帖子详情页统一处理 -->
        <div v-if="comment.replies && comment.replies.length" class="comment-children">
            <!-- 自引用：comment 换成子节点，depth + 1；topic 与 locked 原样透传，否则深层回复判不出楼主 -->
            <comment-item v-for="reply in comment.replies"
                          :key="reply.id"
                          :comment="reply"
                          :depth="depth + 1"
                          :topic="topic"
                          :locked="locked"
                          @reply="emit('reply', $event)"
                          @delete="emit('delete', $event)"/>
        </div>
    </div>
</template>

<style lang="less" scoped>
/* 单个节点：只用上外边距做楼层间距，不用 border/padding，避免嵌套时盒子一层层加宽 */
.comment-node {
    /* 12px 比正文行距略大，楼层之间能看出分隔，又不会把长楼拉得太长 */
    margin-top: 12px;
}

/* 头像 + 内容的一行布局 */
.comment-body {
    /* flex：头像固定宽，内容自适应 */
    display: flex;
    /* 10px 是头像与文字之间的呼吸位，比头像自身的内边距更可控 */
    gap: 10px;
}

/* 头像列：禁止收缩，深色模式下也不参与 flex 分配 */
.comment-avatar {
    /* none = 0 0 auto，长昵称或超长链接都压不小头像 */
    flex: none;
}

/* 内容列：占满剩余宽度 */
.comment-main {
    /* 1 = 可增长可收缩 */
    flex: 1;
    /* 关键：flex 子项默认 min-width:auto，长英文/URL 会把整行撑宽，置 0 才能让 word-break 生效 */
    min-width: 0;
}

/* 昵称 + 时间一行 */
.comment-header {
    /* 水平排列 */
    display: flex;
    /* 垂直居中对齐，字号不同也不会上下错位 */
    align-items: center;
    /* 昵称与时间之间 10px，比紧贴更易读 */
    gap: 10px;
}

/* 昵称：评论里最重要的一行信息 */
.comment-author {
    /* 13px：比正文（14px）略小，让正文当主角 */
    font-size: 13px;
    /* 600 半粗，够醒目又不至于和标题抢 */
    font-weight: 600;
    /* 主题一级文字色，暗色模式下自动反白 */
    color: var(--el-text-color-primary);
}

/* 时间：辅助信息，压到最弱 */
.comment-time {
    /* 12px */
    font-size: 12px;
    /* 次要文字色，与昵称形成层次 */
    color: var(--el-text-color-secondary);
}

/* 「回复 @某人」提示行 */
.reply-to {
    /* 2px：紧贴头部下方，说明它属于同一行信息 */
    margin-top: 2px;
    /* 12px 与时间同档，明确它是附加说明 */
    font-size: 12px;
    /* 次要色，不抢正文注意力 */
    color: var(--el-text-color-secondary);
}

/* 正文：富文本外层容器 */
.comment-text {
    /* 4px 把正文与头部隔开，视觉上分层但不显松散 */
    margin-top: 4px;
    /* 14px 是论坛正文的统一字号 */
    font-size: 14px;
    /* 1.65 倍行高：中文长段落更易读，图片行也不会贴着文字 */
    line-height: 1.65;
    /* 常规文字色（比二级深、比一级浅），长段落不刺眼 */
    color: var(--el-text-color-regular);
    /* 长英文/URL 断词，配合下面的 anywhere 才彻底防溢出（两者覆盖不同浏览器行为） */
    word-break: break-word;
    /* 超长串在任意位置折行，是防横向滚动的最后一道保险 */
    overflow-wrap: anywhere;
}

/* 富文本段落：Quill 输出用 <p> 包行；:deep 才能穿透 scoped 作用到 v-html 生成的内容上 */
.rich-text :deep(p) {
    /* 上下 4px，比浏览器默认的 1em 紧凑很多，评论里不需要大的段落间距 */
    margin: 4px 0;
}

/* 首段去掉上边距：否则正文第一行会比头部多空一段 */
.rich-text :deep(p:first-child) {
    /* 顶部归零，与 .comment-text 的 margin-top 配合刚好 4px */
    margin-top: 0;
}

/* 末段去掉下边距：否则操作栏与正文之间会多出一段空白 */
.rich-text :deep(p:last-child) {
    /* 底部归零，间距交给 .comment-actions 的 margin-top */
    margin-bottom: 0;
}

/* 正文里的图片：粘贴/上传进来的原图可能很宽，必须限宽 */
.rich-text :deep(img) {
    /* 最大不超过容器宽度，避免撑出横向滚动条 */
    max-width: 100%;
    /* 高度自适应，保持比例不拉伸 */
    height: auto;
    /* 4px 小圆角，与卡片圆角呼应 */
    border-radius: 4px;
    /* 去掉行内图片下方的基线空隙，否则图片下面会多出一条缝 */
    vertical-align: middle;
}

/* 正文里的链接：用主题主色区分可点 */
.rich-text :deep(a) {
    /* 主色与站点链接色一致，暗色模式下自动适配 */
    color: var(--el-color-primary);
}

/* 引用块：Quill 的 blockquote 默认样式太素，重画一条左边线 */
.rich-text :deep(blockquote) {
    /* 上下 6px，比段落稍大，让它像一块独立区域 */
    margin: 6px 0;
    /* 上下 4 左右 10：左侧留白给竖线 */
    padding: 4px 10px;
    /* 左侧 3px 实线，颜色用边框色变量 */
    border-left: 3px solid var(--el-border-color);
    /* 引用内容降级成次要色 */
    color: var(--el-text-color-secondary);
}

/* 代码块 */
.rich-text :deep(pre) {
    /* 与引用块同档的上下间距 */
    margin: 6px 0;
    /* 8px 上下内边距 + 10px 左右，代码不贴边 */
    padding: 8px 10px;
    /* 长代码横向滚动，不换行破坏缩进语义 */
    overflow-x: auto;
    /* 4px 圆角与图片一致 */
    border-radius: 4px;
    /* 浅填充底色，暗色模式下自动变深 */
    background: var(--el-fill-color-light);
}

/* 行内代码（pre 内的 code 会同时命中这两条，这里的底色会被覆盖成同色，视觉上仍统一） */
.rich-text :deep(code) {
    /* 1px 上下 4px 左右：刚好包住一行文字 */
    padding: 1px 4px;
    /* 3px 小圆角，行内块不宜太圆 */
    border-radius: 3px;
    /* 与 pre 同一填充色，保持「代码」这一个语义 */
    background: var(--el-fill-color-light);
    /* 等宽字体，代码必需 */
    font-family: monospace;
}

/* 有序/无序列表：两条选择器合并，样式完全一致 */
.rich-text :deep(ul),
.rich-text :deep(ol) {
    /* 上下 4px，与段落同档 */
    margin: 4px 0;
    /* 左内边距 22px 给项目符号留位，写 0 会导致符号被裁掉 */
    padding-left: 22px;
}

/* 操作栏：回复 / 删除 */
.comment-actions {
    /* 水平排列 */
    display: flex;
    /* 两个按钮之间 14px，比常规 gap 大一点便于点中 */
    gap: 14px;
    /* 4px 与正文分开，不贴字 */
    margin-top: 4px;
    /* 12px：操作是次要信息，不应与正文同字号 */
    font-size: 12px;
}

/* 操作按钮：用 span 模拟按钮，省掉 el-button 的盒模型与内边距 */
.comment-action-btn {
    /* 次要色，hover 才变主题色 */
    color: var(--el-text-color-secondary);
    /* 手型光标，明确可点 */
    cursor: pointer;
    /* 禁止选中：连点两下不会把「删除」两个字选中变蓝 */
    user-select: none;
}

/* hover：变主题色，给出可点击反馈 */
.comment-action-btn:hover {
    /* 与站点链接色一致 */
    color: var(--el-color-primary);
}

/* 危险操作（删除）的 hover：用危险色与「回复」区分，避免误点 */
.comment-action-btn.danger:hover {
    /* 红色，是 Element Plus 的语义色 */
    color: var(--el-color-danger);
}

/* 子回复容器：目前只作为语义分组与定位参照 */
.comment-children {
    /* relative 便于以后加左侧竖线/连接线时做绝对定位基准，本身不引入布局变化 */
    position: relative;
}
</style>
