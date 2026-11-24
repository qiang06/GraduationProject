<!--
  教务通知详情（/index/notices/:id）。
  正文是管理员用 RichTextEditor 编辑、后端 ContentSanitizer 白名单过滤后的 HTML，
  所以可以放心用 v-html 渲染（script / onerror / javascript: 都已被剥掉）。
  加载失败（通知被删/不存在）时弹提示并退回列表，不留一个空白页。
-->
<script setup>
import {onMounted, ref} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import {ArrowLeft} from '@element-plus/icons-vue'
import LightCard from '@/components/LightCard.vue'
import {ElMessage} from 'element-plus'
import {apiCampusNoticeDetail} from '@/net/api'

const route = useRoute()
const router = useRouter()
const notice = ref(null)
const loading = ref(true)

/**
 * 按路由参数 id 拉详情。
 * loading 初值就是 true：模板里 v-loading 靠它，避免首帧闪出「通知不存在」的空态。
 */
function load() {
    loading.value = true
    apiCampusNoticeDetail(route.params.id, data => {
        notice.value = data
        loading.value = false
    }, message => {
        loading.value = false
        ElMessage.warning(message)
        router.push('/index/notices')
    })
}

/** 格式化成「YYYY-MM-DD HH:mm」（与列表页保持一致） */
function formatTime(time) {
    if (!time) return ''
    const d = new Date(time)
    const pad = n => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

onMounted(load)
</script>

<template>
    <div class="notice-detail-page" v-loading="loading">
        <div class="back-bar" @click="router.push('/index/notices')">
            <el-icon><ArrowLeft/></el-icon>
            返回通知列表
        </div>
        <light-card v-if="notice">
            <div class="notice-head">
                <el-tag v-if="notice.top === 1" type="danger" size="small">置顶</el-tag>
                <el-tag size="small" effect="plain">{{ notice.category }}</el-tag>
                <h1>{{ notice.title }}</h1>
            </div>
            <div class="notice-meta">
                <span>{{ notice.publisher }}</span>
                <el-divider direction="vertical"/>
                <span>{{ formatTime(notice.publishTime) }}</span>
            </div>
            <el-divider/>
            <!-- content 已过 jsoup 白名单，可直接渲染；样式在下方 :deep 里统一排版 -->
            <div class="notice-content" v-html="notice.content"></div>
        </light-card>
        <!-- 加载完成但没有数据：提示已删除（正常情况下会自动跳回列表） -->
        <div v-else-if="!loading" class="empty">通知不存在或已被删除</div>
    </div>
</template>

<style scoped>
.notice-detail-page {
    max-width: 860px;
    margin: 20px auto;
    padding: 0 16px;
}

.back-bar {
    display: flex;
    align-items: center;
    gap: 4px;
    padding: 4px 0 12px;
    color: grey;
    font-size: 14px;
    cursor: pointer;
}

.back-bar:hover {
    color: var(--el-color-primary);
}

.notice-head {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
}

.notice-head h1 {
    width: 100%;
    margin: 8px 0 0;
    font-size: 24px;
    line-height: 1.45;
    color: var(--el-text-color-primary);
}

.notice-meta {
    display: flex;
    align-items: center;
    gap: 6px;
    margin-top: 10px;
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

.notice-content {
    font-size: 15px;
    line-height: 1.85;
    color: var(--el-text-color-regular);
    word-break: break-word;
}

.notice-content :deep(p) {
    margin: 8px 0;
}

.notice-content :deep(img) {
    max-width: 100%;
    height: auto;
    border-radius: 4px;
}

.notice-content :deep(blockquote) {
    margin: 10px 0;
    padding: 6px 12px;
    border-left: 3px solid var(--el-border-color);
    color: var(--el-text-color-secondary);
}

.notice-content :deep(pre) {
    padding: 10px;
    overflow-x: auto;
    border-radius: 4px;
    background: var(--el-fill-color-light);
}

.notice-content :deep(ul),
.notice-content :deep(ol) {
    padding-left: 24px;
}

.empty {
    padding: 60px 0;
    text-align: center;
    color: grey;
}
</style>
