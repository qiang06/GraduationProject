<!--
  教务通知列表（/index/notices）。
  数据由管理员在 /admin/campus 维护（学校没有开放教务接口，见 AGENTS.md 坑 23），
  列表返回的是「标题 + 纯文本摘要」，正文只有详情页才拉。
  置顶由后端排序保证（top=1 优先，其次按发布时间倒序），前端只负责画个「置顶」标签。

  架构位置：路由 /index/notices，渲染在 IndexView 的 router-view 里；数据来源 GET /api/campus/notices。
  设计取舍：分类 chips 只改本地状态并重新请求，不跳子路由 —— 少一层路由、也就少一份 keep-alive 状态要清。
  坑：分页参数统一用字符串发送（后端 VO 用 @Pattern 校验数字串），切分类/搜索必须回到第 1 页，
  否则会停在「第 3 页但只有 1 页数据」的空白页上，用户会误以为没有通知。
-->
<script setup>
import {onMounted, ref} from 'vue'
import {useRouter} from 'vue-router'
import LightCard from '@/components/LightCard.vue'
import {ElMessage} from 'element-plus'
import {apiCampusNotices} from '@/net/api'

/** 路由器：列表卡片点击后跳到详情页 /index/notices/{id} */
const router = useRouter()
// 分类是固定枚举（后端 db_notice.category 存的是字符串），「全部」表示不传 category 参数
// 之所以在前端写死：分类由管理员在后台手填，没做分类表；枚举化后 chips 数量固定，不会随数据抖动
const categories = ['全部', '教务', '考试', '选课', '其他']
/** 当前选中的分类，初值「全部」；等于「全部」时故意不传 category，让后端走不限分类的分支 */
const activeCategory = ref('全部')
/** 搜索关键词，绑定到搜索框；只在回车/按钮/清空时提交，不做输入即搜（避免每敲一个字都打一次接口） */
const keyword = ref('')
/** 当前页通知数组，元素为后端 NoticePreviewVO（id/title/category/summary/publisher/publishTime/top） */
const notices = ref([])
/** 加载中标志，驱动列表区域的 v-loading；初值 false，首屏由 onMounted 里的 load 立刻置 true */
const loading = ref(false)
/** 当前页码，从 1 开始，与 el-pagination 双向绑定；切换分类/搜索时会被重置为 1 */
const page = ref(1)
/** 总条数，来自后端分页对象的 total；只有它大于 pageSize 时才渲染分页条 */
const total = ref(0)
/** 每页条数，前端固定 10；与后端分页对象的 size 无关，这里只用于控制分页条是否出现 */
const pageSize = 10

/**
 * 加载某一页通知。
 * 分页参数按字符串发送：后端 request VO 用 @Pattern 校验数字串，
 * 传 number 时 axios 会正常序列化，但和校验规则对不上时容易互相踩坑，统一用 String。
 * <p>副作用：会改写 loading / page / notices / total，并可能弹 ElMessage 提示。
 *
 * @param target 目标页码，默认 1；切分类与搜索都显式传 1，翻页时由 el-pagination 传入
 */
function load(target = 1) {
    // 先开 loading，再发请求：网络慢时用户能立刻看到反馈，也顺带挡住重复点击
    loading.value = true
    // 记录当前页：pagination 的 current-page 绑的是 page，这里必须同步，否则高亮页码会和内容错位
    page.value = target
    // 按字符串装配分页参数，与后端 @Pattern 的数字串校验保持一致（见函数注释）
    const params = {page: String(target), size: String(pageSize)}
    // 「全部」是伪分类，不传 category 才表示不过滤；否则会把字面量「全部」当成分类名去查，结果必空
    if (activeCategory.value !== '全部') params.category = activeCategory.value
    // 关键词先 trim 再判空：避免用户只敲了空格就带一个空 keyword 参数过去
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    apiCampusNotices(params, data => {
        // items 兜底成空数组：后端无数据时可能返回 null，直接塞给 v-for 会报错
        notices.value = data.items || []
        // total 可能是字符串或其他类型，统一转成 Number 再和 pageSize 比较（避免 '9' > 10 之类的字符串比较陷阱）
        total.value = Number(data.total || 0)
        // 成功后才关 loading，保证列表内容与遮罩切换在同一帧
        loading.value = false
    }, message => {
        // 失败同样要关 loading，否则遮罩一直转、页面像卡死
        loading.value = false
        // warning 而非 error：多为参数类业务错误（如 keyword 超长），不是系统异常
        ElMessage.warning(message)
        // 注意这里不清空 notices：保留上一页数据比闪成空白更友好，用户可以直接改条件重试
    })
}

/** 切换分类：重置到第 1 页，否则会出现「第 3 页没有数据」的空白 */
function selectCategory(category) {
    // 先记录选中项，chips 的 active 样式依赖它，点击后要立刻高亮
    activeCategory.value = category
    // 再按第 1 页重新请求；不这样做会沿用旧页码，新分类条数不足时页面直接空白
    load(1)
}

/** 搜索（回车或点按钮）：同样回到第 1 页 */
function search() {
    // 关键词变了，旧页码没有意义，固定从第 1 页开始
    load(1)
}

/** 统一格式化成「YYYY-MM-DD HH:mm」；后端 datetime 直接序列化成 ISO 串，交给浏览器解析 */
function formatTime(time) {
    // 空值返回空串：new Date(null) 会得到 1970 年，比留白更容易误导人
    if (!time) return ''
    // 交给浏览器解析 ISO 串，按本地时区显示；与详情页同一套实现，保证两页时间字符串一致
    const d = new Date(time)
    // 补零工具：个位数月份/日期不补零会变成 2025-8-9，视觉上参差不齐
    const pad = n => String(n).padStart(2, '0')
    // 月份 0 起算所以要 +1；精确到分钟即可，通知不需要秒级精度
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

// 首屏加载第 1 页；用箭头包一层是为了把事件对象传参和显式页码分开，避免误把 Event 当页码
onMounted(() => load(1))
</script>

<template>
    <!-- 页面容器：定宽居中，和课程表/图书馆保持同一版心宽度 -->
    <div class="campus-page">
        <!-- 页头：左侧标题与说明，右侧搜索框；窄屏时由媒体查询改成上下排列 -->
        <div class="campus-head">
            <div>
                <!-- 页面标题：保持与左侧菜单项文字一致，方便用户确认当前所在模块 -->
                <div class="campus-title">教务通知</div>
                <!-- 一句话说明数据来源，提前打消「为什么不实时」的疑问（本地维护，非学校接口） -->
                <div class="campus-hint">教务处、学生处等发布的校园通知，由管理员统一维护</div>
            </div>
            <!-- 搜索框：回车与点「清空」都会触发 search，不用再单独点按钮 -->
            <el-input v-model="keyword" placeholder="搜索通知标题..." clearable style="width: 260px"
                      @keyup.enter="search" @clear="search">
                <!-- append 插槽做成按钮，鼠标用户可以点，键盘用户直接回车，两条路径同一个函数 -->
                <template #append>
                    <el-button @click="search">搜索</el-button>
                </template>
            </el-input>
        </div>

        <!-- 分类 chips：纯前端筛选，点击即重新请求（不换路由） -->
        <!-- 固定 5 个 chip 用 v-for 渲染：新增分类只需改 categories 数组，不必动模板 -->
        <div class="category-row">
            <!-- key 用分类名：枚举里没有重复名，比用下标稳定（下标会随枚举顺序变化而错位复用节点） -->
            <div v-for="category in categories" :key="category" class="category-chip"
                 :class="{active: activeCategory === category}" @click="selectCategory(category)">
                {{ category }}
            </div>
        </div>

        <!-- 列表区：v-loading 只盖列表，页头与 chips 仍可操作（加载中也能换分类） -->
        <div v-loading="loading" class="notice-list">
            <!-- 空态判定要看 !loading：加载中 notices 还是空数组，不加判断会先闪一下「暂时没有通知」 -->
            <div v-if="!loading && notices.length === 0" class="empty">
                暂时没有通知
            </div>
            <!-- 卡片整块可点，直接 push 详情路由；id 用字符串拼接而非模板字符串，省掉引号转义 -->
            <light-card v-for="notice in notices" :key="notice.id" class="notice-card"
                        @click="router.push('/index/notices/' + notice.id)">
                <!-- 标题行：置顶标签 + 分类标签 + 标题，标题 flex:1 自动占满剩余宽度并省略 -->
                <div class="notice-top">
                    <!-- top===1 才显示「置顶」；category 由管理员填写 -->
                    <el-tag v-if="notice.top === 1" type="danger" size="small">置顶</el-tag>
                    <!-- 分类标签用 plain 描边样式：多个标签并排时不至于色块太重压住标题 -->
                    <el-tag size="small" effect="plain">{{ notice.category }}</el-tag>
                    <span class="notice-title">{{ notice.title }}</span>
                </div>
                <!-- summary 是后端抽的正文纯文本摘要，不含 HTML -->
                <div class="notice-summary">{{ notice.summary }}</div>
                <!-- 元信息：发布单位 + 发布时间，左右分布用 gap 26 行内的 gap 控制，不额外加分隔符 -->
                <div class="notice-meta">
                    <span>{{ notice.publisher }}</span>
                    <span>{{ formatTime(notice.publishTime) }}</span>
                </div>
            </light-card>
        </div>

        <!-- 只有一页时不显示分页条 -->
        <!-- 用 total 而不是 notices.length：后者只是当前页条数，永远等于 pageSize，等于永远显示分页条 -->
        <div v-if="total > pageSize" class="pager">
            <!-- current-page 双向绑定 page，切换页码后 el-pagination 触发 current-change 把新页码交给 load -->
            <el-pagination v-model:current-page="page" :page-size="pageSize" :total="total"
                           layout="prev, pager, next" background @current-change="load"/>
        </div>
    </div>
</template>

<style scoped>
/* 页面版心：980px 比详情页（860px）宽一点，列表要放标签和长标题 */
.campus-page {
    max-width: 980px;
    margin: 20px auto;
    padding: 0 16px;
}

/* 页头：底对齐让标题与右侧搜索框在同一水平线，两端分布 */
.campus-head {
    display: flex;
    align-items: flex-end;
    justify-content: space-between;
    /* 搜索框固定宽 + 标题自适应，用 space-between 让两边靠到容器两端 */
    gap: 16px;
    margin-bottom: 14px;
}

/* 主标题：22px / 700 字重，与左侧菜单的层级拉开差距 */
.campus-title {
    font-size: 22px;
    font-weight: 700;
    color: var(--el-text-color-primary);
}

/* 副说明：13px 次要色，解释数据来源，不抢标题 */
.campus-hint {
    margin-top: 4px;
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* chips 行：允许换行，窄屏时自动折成两行而不是横向溢出 */
.category-row {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    margin-bottom: 12px;
}

/* 单个 chip：透明边框是给 active 态预留的，切换时尺寸不跳动 */
.category-chip {
    padding: 2px 10px;
    border: 1px solid transparent;
    border-radius: 3px;
    /* 底色只比页面稍深一档，选中态靠边框色区分；不用主题色是为了不和置顶/分类标签撞色 */
    background: #f5f5f5;
    font-size: 14px;
    color: var(--el-text-color-regular);
    cursor: pointer;
    transition: background-color .2s;
}

/* 悬停加深底色，给可点一个即时反馈 */
.category-chip:hover {
    background: #dadada;
}

/* 选中态：只改边框色 + 加粗，不改底色 —— 改底色会和 hover 态混淆，看不出哪个是已选 */
.category-chip.active {
    border-color: #ead4c4;
    font-weight: 600;
}

/* .dark 挂在 html 上、不在本组件作用域内，必须用 :global 才能命中深色主题覆盖 */
:global(.dark) .category-chip {
    background: #282828;
}

/* 深色下悬停提亮（不是加深），与浅色主题的对比方向相反才符合直觉 */
:global(.dark) .category-chip:hover {
    background: #5e5e5e;
}

/* 深色下选中态边框换成暖灰，避免 #ead4c4 在暗背景上刺眼 */
:global(.dark) .category-chip.active {
    border-color: #64594b;
}

/* 列表容器：纵向排列 + 10px 间距；min-height 兜住加载瞬间的高度塌陷，防止页面跳动 */
.notice-list {
    display: flex;
    flex-direction: column;
    gap: 10px;
    min-height: 120px;
}

/* 卡片：整块可点，所以给手型光标；transform 过渡为悬停浮起做准备 */
.notice-card {
    cursor: pointer;
    transition: transform .15s ease;
}

/* 悬停上浮 2px：只做位移不做阴影，深色主题下阴影几乎看不见 */
.notice-card:hover {
    transform: translateY(-2px);
}

/* 标题行：标签与标题基线对齐（center），间距 8px */
.notice-top {
    display: flex;
    align-items: center;
    gap: 8px;
}

/* 标题：flex:1 + min-width:0 是省略号生效的必要条件（否则 flex 子项不会收缩到内容宽度以下） */
.notice-title {
    flex: 1;
    min-width: 0;
    font-size: 16px;
    font-weight: 600;
    /* 用主题的 primary 而不是纯黑：深色主题切换时会自动变成浅色，不必再写覆盖 */
    color: var(--el-text-color-primary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

/* 摘要：最多两行，用 -webkit-line-clamp 截断（浏览器兼容够用），省掉后端截字数的逻辑 */
.notice-summary {
    margin-top: 6px;
    font-size: 13px;
    line-height: 1.6;
    /* 13px/1.6 比正文小一档，读起来像「补充说明」；overflow:hidden 是 line-clamp 生效的前提，别删 */
    color: var(--el-text-color-secondary);
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
}

/* 元信息：发布单位与时间横排，12px 次要色，压在卡片最底部 */
.notice-meta {
    display: flex;
    gap: 16px;
    /* 16px 比 8px 更能看出「发布单位」和「发布时间」是两类信息，而不是一句话的两段 */
    margin-top: 8px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 空态：40px 上下留白 + 居中灰字，比贴顶更像「这块确实没数据」而不是渲染出错 */
.empty {
    padding: 40px 0;
    text-align: center;
    color: grey;
}

/* 分页条居中：只有条目多于一页时才渲染（见模板里的 total > pageSize） */
.pager {
    display: flex;
    justify-content: center;
    margin-top: 18px;
}

/* 窄屏（≤700px）：页头改上下排列，搜索框拉满整行，否则 260px 固定宽会挤压标题 */
@media (max-width: 700px) {
    /* 窄屏下页头由横排改上下堆叠：搜索框 stretch 后自动占满整行，260px 固定宽不再挤压标题 */
    .campus-head {
        flex-direction: column;
        align-items: stretch;
    }
}
</style>
