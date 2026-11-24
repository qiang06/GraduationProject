<!--
  消息列表（/index/notifications）。
  数据只取第一页 50 条：这是个人消息面板而不是消息中心，条目多了意义不大，
  后端 /api/notification/list 的 size 上限也是 50。
  「未读数」由 /api/notification/unread 单独返回，不靠本地统计，避免翻页/只读一页时算错。
  点条目 = 标已读 + 按 item.url 跳转（评论/点赞/系统通知的目标页由后端写入）。
-->
<script setup>
import {onMounted, ref} from 'vue'
import {Bell, Check, Finished} from '@element-plus/icons-vue'
import {useRouter} from 'vue-router'
import {
    apiNotificationList,
    apiNotificationRead,
    apiNotificationReadAll,
    apiNotificationUnread
} from '@/net/api'
import {ElMessage} from 'element-plus'
import LightCard from '@/components/LightCard.vue'

const router = useRouter()
const items = ref([])
const loading = ref(false)
// 未读条数：顶栏文案与「全部已读」按钮的可用状态都用它
const unread = ref(0)

/** 一次性拉列表 + 未读数；两个请求互不依赖，所以不串行等待 */
function load() {
    loading.value = true
    apiNotificationList(1, 50, data => {
        items.value = data.items || []
        loading.value = false
    }, message => {
        ElMessage.warning(message)
        loading.value = false
    })
    apiNotificationUnread(data => unread.value = data.count || 0)
}

/**
 * 点击一条消息：先标已读，再跳转。
 * 已经是已读状态就跳过请求（后端对已读也会返回 false，不发这一趟更省事）；
 * 未读数本地 -1 而不是重新请求，用 Math.max 兜住 0，避免出现负数。
 */
function markRead(item) {
    if (!item.read) {
        apiNotificationRead(item.id, () => {
            item.read = 1
            unread.value = Math.max(0, unread.value - 1)
        })
    }
    if (item.url) router.push(item.url)
}

/** 全部标记已读：成功后本地把所有条目的 read 置 1（不重新拉列表，省一次请求） */
function markAllRead() {
    apiNotificationReadAll(() => {
        items.value.forEach(item => item.read = 1)
        unread.value = 0
        ElMessage.success('已全部标记为已读')
    })
}

onMounted(load)
</script>

<template>
    <div class="notification-page">
        <div class="page-heading">
            <!-- 未读数 > 0 时显示具体条数，否则提示暂无未读 -->
            <div><h1>消息列表</h1><p>{{ unread ? '有 ' + unread + ' 条未读消息' : '暂无未读消息' }}</p></div>
            <!-- 没有未读时禁用，避免空请求 -->
            <el-button type="primary" plain :icon="Finished" @click="markAllRead" :disabled="!unread">全部已读</el-button>
        </div>
        <div v-loading="loading" class="notification-list">
            <!-- unread 类给左侧加一条主题色竖线，作为「未读」的视觉强调 -->
            <LightCard v-for="item in items" :key="item.id" class="notification-item" :class="{unread: !item.read}" @click="markRead(item)">
                <div class="notification-icon"><el-icon><Bell/></el-icon></div>
                <div class="notification-main">
                    <div class="notification-title"><strong>{{ item.title }}</strong><el-tag v-if="!item.read" size="small" type="danger">未读</el-tag></div>
                    <!-- content 是后端生成的纯文本摘要（不是 HTML），所以用插值而非 v-html -->
                    <div class="notification-content">{{ item.content }}</div>
                    <time>{{ new Date(item.time).toLocaleString() }}</time>
                </div>
                <el-icon v-if="!item.read" class="mark-icon"><Check/></el-icon>
            </LightCard>
            <!-- 空态：加载完成且确实没有数据时才显示 -->
            <div v-if="!items.length && !loading" class="empty-state">还没有新的消息</div>
        </div>
    </div>
</template>

<style scoped>
.notification-page { max-width:900px; margin:20px auto; padding:0 16px; }
.page-heading { display:flex; justify-content:space-between; align-items:center; gap:16px; margin-bottom:16px; }
h1 { margin:0; font-size:24px; color:var(--el-text-color-primary); }
p { margin:6px 0 0; color:var(--el-text-color-secondary); }
.notification-list { display:flex; flex-direction:column; gap:10px; min-height:120px; }
.notification-item { display:flex; align-items:flex-start; gap:12px; cursor:pointer; transition:background-color .2s ease; }
.notification-item:hover { background:var(--el-fill-color-light); }
.notification-item.unread { border-left:3px solid var(--el-color-primary); }
.notification-icon { width:32px; height:32px; display:grid; place-items:center; color:var(--el-color-primary); }
.notification-main { flex:1; min-width:0; }
.notification-title { display:flex; align-items:center; gap:8px; margin-bottom:6px; }
.notification-content { color:var(--el-text-color-regular); line-height:1.5; overflow-wrap:anywhere; }
time { display:block; margin-top:8px; color:var(--el-text-color-secondary); font-size:12px; }
.mark-icon { color:var(--el-color-success); margin-top:4px; }
.empty-state { padding:48px 0; text-align:center; color:var(--el-text-color-secondary); }
@media (max-width:640px) { .page-heading { align-items:flex-start; flex-direction:column; } }
</style>
