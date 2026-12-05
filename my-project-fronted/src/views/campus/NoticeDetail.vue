<!--
  教务通知详情（/index/notices/:id）。
  正文是管理员用 RichTextEditor 编辑、后端 ContentSanitizer 白名单过滤后的 HTML，
  所以可以放心用 v-html 渲染（script / onerror / javascript: 都已被剥掉）。
  加载失败（通知被删/不存在）时弹提示并退回列表，不留一个空白页。

  架构位置：路由 /index/notices/:id（router/index.js），渲染在 IndexView 的 router-view 里，左侧菜单常驻。
  数据只来自 GET /api/campus/notices/{id}；本页不写库、不判断权限（接口本身要登录，未登录由 net/index.js 统一踢回）。
  关键坑：notice 为 null 且 loading=false 才会显示空态，所以 loading 初值必须是 true，
  否则首帧会先闪一下「通知不存在」再被真实内容替换。
  另：本页没有 watch 路由参数，同组件内切换 id 不会自动重载（当前入口都从列表点进，够用）。
-->
<script setup>
import {onMounted, ref} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import {ArrowLeft} from '@element-plus/icons-vue'
import LightCard from '@/components/LightCard.vue'
// 详情页只有「加载失败弹一句提示」这一处交互，所以只引 ElMessage，不引任何表单/弹窗组件
import {ElMessage} from 'element-plus'
import {apiCampusNoticeDetail} from '@/net/api'

/** 当前路由对象：只取 params.id 作为通知主键，本页不关心 query 与其他路由参数 */
const route = useRoute()
/** 编程式导航：返回列表与失败兜底都走它，比 router-link 更适合挂在整行可点的 div 上 */
const router = useRouter()
/** 通知详情对象，null 表示尚未拿到或不存在；字段对应后端 NoticeVO（id/title/category/content/publisher/publishTime/top） */
const notice = ref(null)
/** 加载中标志：同时驱动 v-loading 遮罩与「空态能否显示」，初值 true 的理由见文件头注释 */
const loading = ref(true)

/**
 * 按路由参数 id 拉详情。
 * loading 初值就是 true：模板里 v-loading 靠它，避免首帧闪出「通知不存在」的空态。
 * <p>失败分支不只弹提示，还会 push 回列表：否则用户会停在一个永远空白的详情页上，
 * 只能靠浏览器后退才发现「已经没这条通知了」。
 */
function load() {
    // 每次调用先复位 loading：前进/后退回来时把上一轮的错误态盖掉，遮罩立刻出现
    loading.value = true
    // id 直接传路由里的字符串，后端 @PathVariable 按 Integer 解析，这里不做类型转换
    apiCampusNoticeDetail(route.params.id, data => {
        // 覆盖式赋值：本页不做局部更新，整块替换最省心，也不会残留上一条通知的字段
        notice.value = data
        // 数据到手后才关 loading，保证遮罩与内容切换在同一帧完成，看不到半截页面
        loading.value = false
    }, message => {
        // 失败也必须关 loading，否则遮罩一直转、用户会以为还在加载
        loading.value = false
        // 用 warning 而不是 error：多数是「通知已被删除」这类业务结果，不是系统故障
        ElMessage.warning(message)
        // 退回列表；此时 notice 仍是 null，即使跳转被打断，页面也只会显示空态而不会渲染半截数据
        router.push('/index/notices')
    })
}

/** 格式化成「YYYY-MM-DD HH:mm」（与列表页保持一致） */
// 入参是后端 datetime 序列化出的 ISO 串；返回空串表示时间缺失（脏数据），由模板原样留白
function formatTime(time) {
    // 空值直接返回空串：new Date(null) 会得到 1970-01-01，比留白更容易误导人
    if (!time) return ''
    // 交给浏览器解析 ISO 串；不带时区后缀时按本地时区解释，与列表页显示口径一致
    const d = new Date(time)
    // 补零工具：getMonth/getDate 返回个位数月份时不补零会得到 2025-8-9，和列表视觉不齐
    const pad = n => String(n).padStart(2, '0')
    // 月份从 0 起算所以要 +1；只精确到分钟，秒与毫秒对通知没有意义
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

// 首屏挂载即拉详情；本页没有分页/筛选，不需要把 load 暴露给模板重复触发
onMounted(load)
</script>

<template>
    <!-- 整页容器：v-loading 盖住整个页面而不是只盖卡片，避免加载中正文还能被点中 -->
    <div class="notice-detail-page" v-loading="loading">
        <!-- 返回条整行可点：列表与详情是高频往返，点击热区比只有小箭头友好 -->
        <div class="back-bar" @click="router.push('/index/notices')">
            <!-- Element Plus 图标组件，尺寸跟随 .back-bar 的 font-size，不单独设 size -->
            <el-icon><ArrowLeft/></el-icon>
            返回通知列表
        </div>
        <!-- 只有拿到数据才渲染正文；统一用 LightCard 保持与其它卡片一致的圆角/阴影/深色适配 -->
        <light-card v-if="notice">
            <!-- 头部：置顶标签 + 分类标签 + 标题；flex-wrap 让长标题整体换行到下一行 -->
            <div class="notice-head">
                <!-- 仅 top===1 显示置顶，用 danger 色是为了在浅色背景上一眼扫到 -->
                <el-tag v-if="notice.top === 1" type="danger" size="small">置顶</el-tag>
                <!-- 分类是管理员自由填写的字符串（教务/考试/选课…），这里只展示，不做枚举校验 -->
                <el-tag size="small" effect="plain">{{ notice.category }}</el-tag>
                <!-- 标题用 h1：既让视觉层级与文档大纲一致，也方便浏览器/读屏软件定位主体 -->
                <h1>{{ notice.title }}</h1>
            </div>
            <!-- 元信息行：发布单位 + 竖分隔线 + 发布时间，用次要色弱化，避免抢正文 -->
            <div class="notice-meta">
                <span>{{ notice.publisher }}</span>
                <el-divider direction="vertical"/>
                <!-- 时间统一走 formatTime，保证与列表页字符串完全一致，用户能对照着看 -->
                <span>{{ formatTime(notice.publishTime) }}</span>
            </div>
            <el-divider/>
            <!-- content 已过 jsoup 白名单，可直接渲染；样式在下方 :deep 里统一排版 -->
            <div class="notice-content" v-html="notice.content"></div>
        </light-card>
        <div v-else-if="!loading" class="empty">通知不存在或已被删除</div>
        <!-- 上面这条 v-else-if 接的是 v-if="notice"：加载完成却仍无数据，说明通知已删（正常会自动跳回列表） -->
    </div>
</template>

<style scoped>
/* 页面容器：定宽居中；正文超过 860px 行长过长，阅读时视线要来回横扫 */
.notice-detail-page {
    max-width: 860px;
    margin: 20px auto;
    padding: 0 16px;
}

/* 返回条：图标与文字基线对齐，下方留 12px 把标题和操作区拉开 */
.back-bar {
    display: flex;
    align-items: center;
    gap: 4px;
    padding: 4px 0 12px;
    /* 灰字 + 手型光标表示可点，但不上按钮样式：返回是次要操作，做成按钮会抢标题的注意力 */
    color: grey;
    font-size: 14px;
    cursor: pointer;
}

/* 悬停换成主题主色，给「可点」一个明确反馈（靠 cursor 不够明显） */
.back-bar:hover {
    color: var(--el-color-primary);
}

/* 头部横向排布：标签在前、标题占满下一行，所以标题单独写 width:100% */
.notice-head {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
}

/* 标题：100% 宽强制换行到底部；行高 1.45 兼顾长标题折行后的可读性 */
.notice-head h1 {
    width: 100%;
    margin: 8px 0 0;
    /* 24px 约等于正文 15px 的 1.6 倍：层级够明显，又不至于把正文挤到首屏之外 */
    font-size: 24px;
    line-height: 1.45;
    color: var(--el-text-color-primary);
}

/* 元信息：13px + 次要色，只作辅助信息，不与标题争夺视觉重心 */
.notice-meta {
    display: flex;
    align-items: center;
    gap: 6px;
    /* 10px 上边距把元信息与长标题隔开，否则折行后的标题会贴到发布单位上 */
    margin-top: 10px;
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 富文本正文：行高 1.85 适合长文阅读；break-word 防止长 URL / 连续英文把卡片撑破 */
.notice-content {
    font-size: 15px;
    line-height: 1.85;
    color: var(--el-text-color-regular);
    word-break: break-word;
}

/* v-html 插进来的节点没有 scoped 的 data 属性，必须用 :deep 才能命中 */
.notice-content :deep(p) {
    margin: 8px 0;
}

/* 图片自适应卡片宽度：管理员粘贴大图时不留横向滚动条，圆角 4px 与卡片风格统一 */
.notice-content :deep(img) {
    max-width: 100%;
    height: auto;
    border-radius: 4px;
}

/* 引用块：左侧 3px 竖线 + 次要色，保留通知里转述上级文件的原格式感 */
.notice-content :deep(blockquote) {
    margin: 10px 0;
    padding: 6px 12px;
    border-left: 3px solid var(--el-border-color);
    color: var(--el-text-color-secondary);
}

/* 代码/预格式块：通知里偶尔贴课表或公式；overflow-x 兜住超宽内容 */
.notice-content :deep(pre) {
    padding: 10px;
    overflow-x: auto;
    border-radius: 4px;
    background: var(--el-fill-color-light);
}

/* 列表缩进 24px：默认的 40px 在窄卡片里会让正文显得大幅缩进 */
.notice-content :deep(ul),
.notice-content :deep(ol) {
    padding-left: 24px;
}

/* 空态：高 60px 的上下留白把提示顶到视觉中心，避免贴顶显得像渲染失败 */
.empty {
    padding: 60px 0;
    text-align: center;
    color: grey;
}
</style>
