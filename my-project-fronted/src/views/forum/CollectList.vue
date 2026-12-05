<!--
  我的收藏（/index/collects）。
  数据来自 /api/forum/collects，按收藏时间倒序，只返回帖子仍然存在的记录
  （作者删帖会级联清互动，所以这里不会出现「点进去 404」）。
  卡片里的「取消收藏」用 @click.stop，避免冒泡触发整卡的跳转。
  在架构中的位置：属于 /index 下的二级页，由 IndexView 的 router-view 渲染，所以复用左侧菜单与登录守卫；
  自身不申请权限、不发额外请求，只调 1 个查询接口 + 1 个切换接口。
  关键设计：接口不分页（见 load 的说明），因此没有「加载更多 / 无限滚动」，整页只有一次请求。
-->
<script setup>
import {onMounted, ref} from 'vue'
import {useRouter} from 'vue-router'
import {ElMessage} from 'element-plus'
import {ArrowLeft, Delete, Star} from '@element-plus/icons-vue'
import LightCard from '@/components/LightCard.vue'
import TopicTag from '@/components/TopicTag.vue'
import {apiForumCollect, apiForumCollects} from '@/net/api'

/** 路由实例：卡片点击跳详情、顶部按钮回广场都走它，避免用 window.location 造成整页重载 */
const router = useRouter()
/** 收藏条目列表，元素是 TopicPreviewVO（id/title/preview/type/username/time/likeCount/collectCount）；空数组表示一条都没有 */
const list = ref([])
/** 列表请求进行中标志：既给 v-loading 当遮罩，也用来压住首屏的空状态文案，避免「先闪一下没有收藏」 */
const loading = ref(false)

/**
 * 拉取收藏列表（接口不分页，一次返回全部）。
 * <p>不分页是后端 /api/forum/collects 的既定设计：单用户的收藏量有限，一次取回省掉前端的页码状态；
 * 代价是收藏特别多时首屏偏重，真要优化得同时改后端返回结构，前端不能单方面加 page 参数。
 * <p>成功与失败两条分支都必须复位 loading，否则失败后遮罩一直盖着，用户连重试的机会都没有。
 */
function load() {
    // 请求发出前先置 loading：遮罩挡住重复点击，同时让下面的空状态判断不成立
    loading.value = true
    // 回调式封装（见 net/index.js）：第一个回调成功、第二个回调失败，这里不返回 Promise
    apiForumCollects(data => {
        // data 为 null（后端 data 为空）时兜底成空数组，否则模板里 v-for 会因 null 报错
        list.value = data || []
        // 数据已落到 list 再复位，保证遮罩消失的瞬间卡片已经渲染出来，不出现白屏
        loading.value = false
    }, message => {
        // 后端/网络给的 message 原样提示；401 已被 net/index.js 统一拦掉并跳登录，这里多是 500 或断网
        ElMessage.warning(message)
        // 失败也必须复位，避免遮罩永久停留
        loading.value = false
    })
}

/**
 * 取消收藏：apiForumCollect 是「切换」语义（已收藏→取消，未收藏→收藏），
 * 这里只会在已收藏的条目上调，所以调用后必为取消；随后重新拉列表让顺序与计数保持准确。
 * <p>为什么不在本地 splice 掉那条：后端取消会把帖子的 collectCount 减一，其它条目的计数同样可能变，
 * 重拉一次能让本页与详情页的数字一致；数据量小，多一次请求可以接受。
 */
function remove(item) {
    // item.id 是帖子 id（不是收藏记录主键）；切换接口按「当前用户 + 该帖子」判断方向
    apiForumCollect(item.id, () => {
        // 先给正向反馈再刷新：用户不用等列表请求回来就知道按钮点生效了
        ElMessage.success('已取消收藏')
        // 重新拉列表：让刚取消的那条消失，并校正剩下的收藏/点赞计数
        load()
    }, message => ElMessage.warning(message))
}

/**
 * 后端返回的是 ISO 时间串，这里按浏览器本地时区展示。
 * <p>toLocaleString() 依赖运行环境的 locale，答辩机是 zh-CN 时得到「2026/11/24 14:00:00」；
 * 不做空值判断的话 new Date(null) 会算出 1970 年，历史数据里时间为 null 就会显示成瞎眼的时间戳。
 */
function formatTime(time) {
    // 三元兜底：字段为 null/空串时返回空串，让模板那一格直接没有内容，而不是显示 1970
    return time ? new Date(time).toLocaleString() : ''
}

// 挂载后拉一次：本页没有筛选、搜索这类需要 watch 的入口，请求只由这一个调用点触发
onMounted(load)
</script>

<template>
    <!-- 整页容器：限宽 900px 居中；收藏是单列列表，比帖子广场的双列更合适长摘要 -->
    <div class="collect-page">
        <!-- 页头：左边标题+说明，右边返回按钮，两端对齐 -->
        <div class="page-heading">
            <div>
                <!-- Star 只是视觉标识，不绑定任何事件 -->
                <h1><el-icon><Star/></el-icon> 我的收藏</h1>
                <!-- 说明文案与后端行为一致：接口已排除被作者删除、被管理员屏蔽（invisible）的帖子 -->
                <p>按收藏时间倒序，只包含还没有被作者删除的帖子</p>
            </div>
            <!-- 回广场用 router.push 走前端路由，左侧菜单与 keep-alive 的列表状态都保留 -->
            <el-button plain :icon="ArrowLeft" @click="router.push('/index')">返回帖子广场</el-button>
        </div>
        <!-- v-loading 绑 loading：请求期间整块盖遮罩，顺带挡住连点 -->
        <div v-loading="loading" class="collect-list">
            <!-- 一条收藏一张卡；key 用帖子 id，收藏与帖子一一对应（表上有 tid+uid 唯一约束），不会重复 -->
            <light-card v-for="item in list" :key="item.id" class="collect-card"
                        @click="router.push(`/index/topic/${item.id}`)">
                <!-- 左侧正文区：flex:1 抢剩余宽度，min-width:0 让内部标题的省略号真正生效 -->
                <div class="collect-main">
                    <!-- 标题行：分类标签 + 标题同一行，标签颜色由分类配置决定 -->
                    <div class="collect-title">
                        <!-- 分类标签的颜色取自分类配置，见 TopicTag.vue -->
                        <topic-tag :type="item.type"/>
                        <!-- 标题不做截断处理，交给 CSS 单行省略；完整标题在详情页看 -->
                        <span>{{ item.title }}</span>
                    </div>
                    <!-- preview 是后端用 ContentPreview 抽的纯文本摘要（超长已截断） -->
                    <div v-if="item.preview" class="collect-preview">{{ item.preview }}</div>
                    <!-- 元信息行：作者 / 收藏时间 / 计数，纯展示不可点 -->
                    <div class="collect-meta">
                        <!-- 作者名：后端返回的 TopicPreviewVO 已做匿名处理，匿名帖这里得到 null 而不是真名 -->
                        <span>{{ item.username }}</span>
                        <!-- 注意这一格是「收藏时间」（db_topic_interact_collect.time），不是发帖时间 -->
                        <span>{{ formatTime(item.time) }}</span>
                        <!-- 计数字段可能是 null（老数据），用 || 0 兜底，防止模板渲染出 undefined -->
                        <span>赞 {{ item.likeCount || 0 }} · 藏 {{ item.collectCount || 0 }}</span>
                    </div>
                </div>
                <!-- .stop 阻止冒泡到整卡的跳转 -->
                <el-button link type="danger" :icon="Delete" @click.stop="remove(item)">取消收藏</el-button>
            </light-card>
            <!-- 空状态：必须同时满足「列表为空」和「不在加载中」，否则首屏请求期间会闪一下「还没有收藏」 -->
            <div v-if="!list.length && !loading" class="empty">还没有收藏任何帖子</div>
        </div>
    </div>
</template>

<style scoped>
/* 页面容器：撑满父容器后用 max-width 收窄并水平居中，margin 的 auto 只作用于左右 */
.collect-page {
    max-width: 900px; /* 900 是单列卡片可读性上限，再宽摘要行会太长 */
    margin: 20px auto; /* 上下留白 20px，左右 auto 居中；父容器不负责居中 */
    padding: 0 16px; /* 小屏时贴边保护，窄于 900px 时由它提供留白 */
}

/* 页头：flex 两端对齐 + 垂直居中；gap 保证标题与按钮在窄屏不会粘在一起 */
.page-heading {
    display: flex;
    justify-content: space-between; /* 标题组靠左、返回按钮靠右 */
    align-items: center; /* 按钮与标题块垂直居中对齐 */
    gap: 16px; /* 换行或挤压时的最小间距 */
    margin-bottom: 16px; /* 与下方列表拉开距离 */
}

/* 页头一级标题：flex 是为了让图标与文字基线对齐，而不是排成两行 */
.page-heading h1 {
    margin: 0; /* 清掉浏览器默认 margin，间距由外层 gap/margin-bottom 统一控制 */
    font-size: 22px;
    display: flex;
    align-items: center; /* 图标与「我的收藏」文字垂直居中 */
    gap: 6px; /* 图标与文字的间距 */
    color: var(--el-text-color-primary); /* 用 Element Plus 变量，跟随全局深色/浅色主题 */
}

/* 副标题说明文字：次要色 + 更小字号，视觉上弱于标题 */
.page-heading p {
    margin: 6px 0 0; /* 只留上边距，紧贴标题下方 */
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 列表容器：纵向 flex 排列 + 统一 10px 间隔，比给每张卡写 margin 更省心 */
.collect-list {
    display: flex;
    flex-direction: column;
    gap: 10px; /* 卡片间距唯一来源，卡片自身不再写 margin */
    min-height: 120px; /* 预留高度：请求中/空列表时页面不会因为高度突变而跳动 */
}

/* 单张收藏卡：左侧正文 + 右侧取消按钮，顶部对齐让按钮固定在标题行的位置 */
.collect-card {
    display: flex;
    justify-content: space-between;
    align-items: flex-start; /* 正文长时按钮不跟着垂直居中漂移 */
    gap: 16px; /* 正文与按钮之间的安全距离 */
    cursor: pointer; /* 整卡可点进详情，用指针形状明示可点击 */
    transition: background-color .2s; /* 只过渡背景色，避免 hover 时触发重排 */
}

/* hover 高亮：用 fill-color-light 变量，深浅色主题都自动适配 */
.collect-card:hover {
    background: var(--el-fill-color-light);
}

/* 正文列：flex:1 吃掉剩余宽度；min-width:0 是关键——flex 子项默认 min-width:auto，
   不置 0 时内部单行省略号（text-overflow）永远不会生效，长标题会把卡片撑破 */
.collect-main {
    flex: 1;
    min-width: 0;
}

/* 标题行：flex 布局让分类标签宽度自适应，标题占剩余空间 */
.collect-title {
    display: flex;
    align-items: center;
    gap: 8px; /* 标签与标题之间的间距 */
    font-weight: 600; /* 标题加粗，与摘要形成层级 */
    color: var(--el-text-color-primary);
}

/* 标题文字超长时单行省略：overflow + text-overflow + white-space 三个属性必须配套，
   缺 white-space: nowrap 就会自动换行，省略号不会出现 */
.collect-title span {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

/* 摘要：-webkit-line-clamp 做两行截断，老写法但 Chrome/Edge 都支持；
   必须同时有 display:-webkit-box 与 overflow:hidden，否则截断不生效、文本直接溢出 */
.collect-preview {
    margin-top: 6px;
    font-size: 13px;
    line-height: 1.6; /* 摘要行高放松一点，长文本更易读 */
    color: var(--el-text-color-regular); /* 比标题弱、比 meta 强的一档颜色 */
    display: -webkit-box;
    -webkit-line-clamp: 2; /* 最多两行，超出用省略号 */
    -webkit-box-orient: vertical;
    overflow: hidden;
}

/* 元信息行：作者/时间/计数横排，gap 拉开；字号最小、颜色最弱，避免抢标题的注意力 */
.collect-meta {
    display: flex;
    gap: 14px;
    margin-top: 8px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 空状态：大块留白 + 居中提示；只在「无数据且不在加载」时出现（见模板 v-if） */
.empty {
    padding: 48px 0; /* 上下大留白，让空白页看起来是有意的而不是渲染失败 */
    text-align: center;
    color: var(--el-text-color-secondary);
}
</style>
