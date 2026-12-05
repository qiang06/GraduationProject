<!--
  消息列表（/index/notifications）。
  数据只取第一页 50 条：这是个人消息面板而不是消息中心，条目多了意义不大，
  后端 /api/notification/list 的 size 上限也是 50。
  「未读数」由 /api/notification/unread 单独返回，不靠本地统计，避免翻页/只读一页时算错。
  点条目 = 标已读 + 按 item.url 跳转（评论/点赞/系统通知的目标页由后端写入）。
  补充：本页不发请求做「轮询」，未读数只在进入页面时刷一次；页内标已读后是本地自减，
  所以同一账号在另一个标签页读掉的消息，这里不会自动同步，刷新页面才准。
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

// 路由实例：点消息后按后端给的 url 跳转
const router = useRouter()
// 消息列表数据；空数组而不是 null，模板里直接 v-for 不用判空
const items = ref([])
// 列表区 loading：只包住列表，不影响顶部标题与「全部已读」按钮
const loading = ref(false)
// 未读条数：顶栏文案与「全部已读」按钮的可用状态都用它
const unread = ref(0)

/** 一次性拉列表 + 未读数；两个请求互不依赖，所以不串行等待 */
function load() {
    // 先置 loading：v-loading 立刻盖住列表，避免看到上一次的旧数据一闪
    loading.value = true
    // 固定第 1 页、每页 50 条；成功与失败都要撤 loading，否则遮罩会一直转
    apiNotificationList(1, 50, data => {
        // data.items 缺失（后端异常返回空对象）时兜底成空数组，模板 v-for 才不会炸
        items.value = data.items || []
        // 成功路径撤遮罩
        loading.value = false
    }, message => {
        // 失败提示由这里显式弹：网络层的统一失败回调只管 code=401，业务错误要页面自己报
        ElMessage.warning(message)
        // 失败也必须撤遮罩，否则页面卡在 loading 状态
        loading.value = false
    })
    // 未读数单独请求，和列表并行发出；不放在上面的回调里，避免列表慢就拖住计数
    apiNotificationUnread(data => unread.value = data.count || 0)
}

/**
 * 点击一条消息：先标已读，再跳转。
 * 已经是已读状态就跳过请求（后端对已读也会返回 false，不发这一趟更省事）；
 * 未读数本地 -1 而不是重新请求，用 Math.max 兜住 0，避免出现负数。
 */
function markRead(item) {
    // item.read 是 0/1（后端 tinyint），已读的条目再点只跳转、不再打接口
    if (!item.read) {
        // 只有后端确认写库成功才改本地状态：失败时列表保持「未读」，用户刷新能看到真实值
        apiNotificationRead(item.id, () => {
            // 直接把当前条目置为已读，触发未读标签与左侧竖线的响应式变化
            item.read = 1
            // 本地自减；Math.max 兜底，防止重复点击/并发把计数减成负数
            unread.value = Math.max(0, unread.value - 1)
        })
    }
    // 无 url 的是纯系统通知（如「已被禁言」），只标已读不跳转，避免跳到不存在的页面
    if (item.url) router.push(item.url)
}

/** 全部标记已读：成功后本地把所有条目的 read 置 1（不重新拉列表，省一次请求） */
function markAllRead() {
    // 只在成功回调里改状态：接口失败时列表仍显示未读，与实际库内状态一致
    apiNotificationReadAll(() => {
        // 逐条置 1 而不是 items.value = []：保留历史消息可见，只是不再高亮
        items.value.forEach(item => item.read = 1)
        // 计数直接归零，比重新请求 unread 少一趟网络往返
        unread.value = 0
        // 明确反馈：全部已读是批量操作，没有这一行用户会怀疑没生效
        ElMessage.success('已全部标记为已读')
    })
}

// 组件挂载后立即加载：本页没有分页与筛选，一次请求就够了
onMounted(load)
</script>

<template>
    <!-- 页面外层：限宽 900px 居中，消息条目一行一条纵向堆叠 -->
    <div class="notification-page">
        <!-- 标题区：左边是标题 + 未读提示，右边是「全部已读」按钮 -->
        <div class="page-heading">
            <!-- 未读数 > 0 时显示具体条数，否则提示暂无未读 -->
            <div><h1>消息列表</h1><p>{{ unread ? '有 ' + unread + ' 条未读消息' : '暂无未读消息' }}</p></div>
            <!-- 没有未读时禁用，避免空请求 -->
            <el-button type="primary" plain :icon="Finished" @click="markAllRead" :disabled="!unread">全部已读</el-button>
        </div>
        <!-- 列表容器：loading 只罩住这块，标题与按钮在加载时仍可操作（虽然此时 unread 多为 0） -->
        <div v-loading="loading" class="notification-list">
            <!-- unread 类给左侧加一条主题色竖线，作为「未读」的视觉强调 -->
            <LightCard v-for="item in items" :key="item.id" class="notification-item" :class="{unread: !item.read}" @click="markRead(item)">
                <!-- 左侧铃铛图标：所有通知类型共用一个图标，类型差异体现在标题文案里 -->
                <div class="notification-icon"><el-icon><Bell/></el-icon></div>
                <!-- 主内容区：标题行、正文摘要、时间三行 -->
                <div class="notification-main">
                    <!-- 标题行：未读时右侧追加一个红色「未读」小标签 -->
                    <div class="notification-title"><strong>{{ item.title }}</strong><el-tag v-if="!item.read" size="small" type="danger">未读</el-tag></div>
                    <!-- content 是后端生成的纯文本摘要（不是 HTML），所以用插值而非 v-html -->
                    <div class="notification-content">{{ item.content }}</div>
                    <!-- 时间按浏览器本地时区格式化：后端存的是 datetime 字符串，直接显示会带 T -->
                    <time>{{ new Date(item.time).toLocaleString() }}</time>
                </div>
                <!-- 右侧绿色勾：再次强调未读状态，与左侧竖线、红色标签三重提示 -->
                <el-icon v-if="!item.read" class="mark-icon"><Check/></el-icon>
            </LightCard>
            <!-- 空态：加载完成且确实没有数据时才显示 -->
            <div v-if="!items.length && !loading" class="empty-state">还没有新的消息</div>
        </div>
    </div>
</template>

<style scoped>
/* 页面容器：限宽 900px + 左右 16px 内边距，窄屏不贴边、宽屏不散架 */
.notification-page { max-width:900px; margin:20px auto; padding:0 16px; }
/* 标题区：两端对齐，标题在左、按钮在右，间距 16px 防止窄屏贴在一起 */
.page-heading { display:flex; justify-content:space-between; align-items:center; gap:16px; margin-bottom:16px; }
/* 一级标题：去掉浏览器默认外边距，字号 24px 与内容区其他页面保持一致 */
h1 { margin:0; font-size:24px; color:var(--el-text-color-primary); }
/* 未读提示文字：次要色、与标题留 6px 间距，作为副标题 */
p { margin:6px 0 0; color:var(--el-text-color-secondary); }
/* 列表纵排 + 10px 间隔；min-height 让 loading 遮罩和空态都有足够高度显示 */
.notification-list { display:flex; flex-direction:column; gap:10px; min-height:120px; }
/* 单条消息：图标与文字顶端对齐（多行内容时不居中），整条可点故用指针光标 */
.notification-item { display:flex; align-items:flex-start; gap:12px; cursor:pointer; transition:background-color .2s ease; }
/* hover 反馈：浅填充色，明确「这一整块可点」 */
.notification-item:hover { background:var(--el-fill-color-light); }
/* 未读状态：左侧 3px 主题色竖线；用 border 而非 outline，不占布局宽度 */
.notification-item.unread { border-left:3px solid var(--el-color-primary); }
/* 铃铛图标框：32px 见方 + grid 居中，作为列表项的固定「头像位」 */
.notification-icon { width:32px; height:32px; display:grid; place-items:center; color:var(--el-color-primary); }
/* 主内容区：flex:1 吃掉剩余宽度；min-width:0 是必须的，否则长文本会把弹性盒子撑破 */
.notification-main { flex:1; min-width:0; }
/* 标题行：标题与「未读」标签横排居中，下留 6px */
.notification-title { display:flex; align-items:center; gap:8px; margin-bottom:6px; }
/* 摘要正文：常规色 + 1.5 行高；anywhere 让超长无空格字符串也能换行，避免横向溢出 */
.notification-content { color:var(--el-text-color-regular); line-height:1.5; overflow-wrap:anywhere; }
/* 时间：独占一行、12px 次要色，弱化为辅助信息 */
time { display:block; margin-top:8px; color:var(--el-text-color-secondary); font-size:12px; }
/* 已读勾：绿色、顶部留 4px 与标题行视觉对齐 */
.mark-icon { color:var(--el-color-success); margin-top:4px; }
/* 空态：上下 48px 留白 + 居中，空旷但不至于像报错 */
.empty-state { padding:48px 0; text-align:center; color:var(--el-text-color-secondary); }
/* 窄屏（<=640px）：标题与按钮改为纵向排列，否则两端对齐会把按钮挤变形 */
@media (max-width:640px) { .page-heading { align-items:flex-start; flex-direction:column; } }
</style>
