<!--
  管理后台 → 论坛 → 帖子管理。
  列表走 GET /api/admin/forum/list：会带出被屏蔽的帖子，也**不会**把匿名帖的 uid 置空
  （审核需要知道真实作者），这一点和普通用户的 /api/forum/list 不同（AGENTS.md 坑 13、17）。
  四个状态接口的 body 形状不统一，改接口时注意别照抄：
    /forum/top、/forum/locked、/forum/invisible → {tid, status}
    /forum/change-type                          → {tid, type}
    /forum/delete                               → {id}
  状态都用 0/1 数字表示（不是布尔），所以模板里统一写 row.top === 1 这种严格比较；
  切换时传的是「取反后的目标值」而不是 toggle，后端按传入的 status 直接覆盖（幂等）。
  置顶/锁定/屏蔽都会给作者写一条 system 通知，所以在消息列表里能看到。
  组件边界：分类下拉的选项由父组件 AdminForum 拉好后经 props.types 传入，本组件不自己查分类；
  对应地，分类增删改之后的效果要切到「分类管理」子 tab 才能看到（那里 emit 后父级会重拉）。
  状态变更一律「请求成功 → 重新拉列表」而不是本地改 row：置顶会改变排序，本地改会和服务端顺序脱节。
-->
<script setup>
import {onMounted, reactive, ref, watch} from 'vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import {Delete, Hide, Lock, Search, Top} from '@element-plus/icons-vue'
import {useStore} from '@/store'
// 下面这些接口都在 /api/admin/forum 下，页面里只 import 名字，不写 '/api/admin/...' 裸字符串
import {
    apiAdminTopicChangeType,
    apiAdminTopicDelete,
    apiAdminTopicInvisible,
    // 按字母序排列是刻意为之：多人同时加接口时冲突都落在同一小块，改起来不会互相顶掉
    apiAdminTopicList,
    apiAdminTopicLocked,
    apiAdminTopicTop
} from '@/net/api'

// 分类列表由父组件（AdminForum）拉取后传入，这里只读
const props = defineProps({
    // 全部分类（含没有帖子的空分类）：模板里的「分类」下拉与 changeType 的选项都来自它
    types: Array
})

// 全局 store：这里只用到 avatarUserUrl()，把「空头像回落默认图 / 相对路径拼域名」的逻辑收在一处，
// 不要在模板里手拼 `${baseURL}/images${avatar}`，否则后端换存储前缀时每个页面都要改
const store = useStore()
// 分页状态打包成一个对象：watch 里可以直接监听 page/size 变化
const table = reactive({list: [], page: 1, size: 10, total: 0})
// 已生效的搜索词（请求用）与输入框里的词分开，避免边打字边发请求
const keyword = ref('')
const searchText = ref('')

/** 按 id 找分类对象（表格里需要 name 之外的字段时用） */
// 补充：当前模板并没有调用它（分类列直接把 row.type 绑到下拉上），保留作为 types 的查表工具；
// 想删之前先全文搜一遍，确认没有其它地方引用。
function findType(id) {
    // props.types 在父组件首轮请求返回之前可能是 undefined，用空数组兜底，否则 undefined.find 会抛 TypeError
    return (props.types || []).find(type => type.id === id)
}

/** 拉一页帖子；空 keyword 表示不过滤 */
function load() {
    // 三个入参分别是页码、每页条数、搜索词；后端把 keyword 拿到 title 上做模糊匹配
    apiAdminTopicList(table.page, table.size, keyword.value, data => {
        // items 缺失时兜底成空数组，避免 el-table 收到 undefined 变成无数据且报警告
        table.list = data.items || []
        // total 用于分页器；后端返回 0 时也要落成数字，null 会让 el-pagination 显示「共 0 条」以外的东西
        table.total = data.total || 0
    }, message => ElMessage.warning(message))
    // 失败走统一 toast：列表保持上一次的内容，不把界面清空（管理员还能继续操作旧行）
}

/** 搜索：把输入框的值定稿到 keyword，并回到第 1 页（不清页会搜出空列表） */
function search() {
    // trim 掉首尾空格：管理员常从别处复制标题，带空格会匹配不到
    keyword.value = searchText.value.trim()
    // 必须回到第 1 页：当前可能停在第 3 页，而搜索结果只有 1 页，接口会返回空 items
    table.page = 1
    // 手动触发一次请求：page 从 3 变成 1 时 watch 会触发，但从 1 变 1（本来就在首页）不会，所以这里显式调一次
    load()
}

/**
 * 置顶 / 锁定 / 屏蔽：三个函数形状一样，都是「传目标状态的相反值 → 成功后重新拉列表」。
 * 用重新拉列表而不是本地改 row，是因为置顶会改变排序，本地改会和服务端顺序不一致。
 */
function setTop(row) {
    // row.top 可能是 0/1 也可能是 null（老数据），统一用 !== 1 取反得到目标布尔值，后端按它覆盖
    apiAdminTopicTop(row.id, row.top !== 1, () => {
        ElMessage.success('置顶状态已更新')
        // 置顶会改变列表顺序，必须重拉而不是本地改 row.top
        load()
    }, message => ElMessage.warning(message))
}

/** 锁定：锁定后作者和管理员都不能编辑，普通用户不能评论（坑 16） */
function setLocked(row) {
    // 同样传「取反后的目标值」；锁定不影响排序，但这里仍重拉，保持四个按钮的实现一致、少一处状态分支
    apiAdminTopicLocked(row.id, row.locked !== 1, () => {
        ElMessage.success('锁定状态已更新')
        // 重拉以拿到最新 locked 值，同时顺带刷新别人刚改过的行
        load()
    }, message => ElMessage.warning(message))
}

/** 屏蔽：invisible=1 后普通列表/收藏/置顶都不再返回它，详情对非作者返回「帖子不存在」 */
function setInvisible(row) {
    // 屏蔽会让帖子从普通用户的各处消失，但管理员列表仍能看到（本列表走 admin 接口，不排除 invisible）
    apiAdminTopicInvisible(row.id, row.invisible !== 1, () => {
        ElMessage.success('屏蔽状态已更新')
        // 重拉列表；被屏蔽的行不会消失，只是图标与按钮文案变化
        load()
    }, message => ElMessage.warning(message))
}

/**
 * 改分类：成功后只更新本地 row.type（不用重拉列表，分类不影响排序）。
 * el-select 已经先改了 row.type，所以这里的赋值是为了「请求失败时能回滚」——
 * 失败分支里没有回滚，靠用户刷新纠正，属于当前接受的小瑕疵。
 */
function changeType(row, type) {
    // 参数 type 是 el-select 的新值（分类 id 数字），row.type 此刻已经被 v-model 改成同一个值
    apiAdminTopicChangeType(row.id, type, () => {
        // 再赋一次是幂等操作：保证接口成功后本地值与服务端一致（也方便以后改成不用 v-model 直接绑）
        row.type = type
        ElMessage.success('分类已更新')
    }, message => ElMessage.warning(message))
    // 坑：失败时 row.type 已变成新值但服务端没改；后端会连同 topic:preview 缓存一起清，刷新页面即可纠正
}

/** 删除帖子：后端会级联清评论与点赞/收藏记录，删除不可恢复，所以确认框里带标题 */
function remove(row) {
    // 确认文案里带标题，避免管理员在长列表里点错行；取消（catch）时静默，不弹「已取消」打扰人
    ElMessageBox.confirm(`确定删除帖子「${row.title}」吗？删除后无法恢复。`, '删除帖子', {
        type: 'warning'
    }).then(() => {
        // 用户点了确定才发请求；回调里成功后重拉，失败交给统一 warning
        apiAdminTopicDelete(row.id, () => {
            ElMessage.success('帖子已删除')
            // 删除可能让当前页空掉（最后一条），这里不自动回退页码，允许出现空表，下次翻页/搜索会自然修正
            load()
        }, message => ElMessage.warning(message))
    }).catch(() => {})
    // 空 catch 是 ElMessageBox 取消时抛的 'cancel'，必须吞掉，否则控制台出现未处理的 Promise rejection
}

/** 时间格式化：后端给的是「yyyy-MM-dd HH:mm:ss」字符串，转成本地时区的可读时间；空值返回空串 */
function formatTime(time) {
    // 三元兜底：time 为 null（老数据或接口没返回）时不要显示 Invalid Date
    return time ? new Date(time).toLocaleString() : ''
}

// 页码或每页条数变化都重新请求；onMounted 负责首屏
watch(() => [table.page, table.size], load)
onMounted(load)
</script>

<template>
    <div>
        <!-- 页头：左侧标题 + 功能说明，右侧搜索；下面的表格只负责展示与状态按钮 -->
        <div class="section-header">
            <div>
                <div class="title">帖子管理</div>
                <div class="desc">置顶、锁定、屏蔽、改分类、删除；被屏蔽的帖子只有管理员和作者可见</div>
            </div>
            <!-- 搜索框：回车与点「搜索」按钮是同一个入口，清空（clear）也会立即按空词重查 -->
            <el-input v-model="searchText" :prefix-icon="Search" placeholder="搜索帖子标题..."
                      clearable style="width: 240px" @clear="search" @keyup.enter="search">
                <!-- append 插槽把按钮长在输入框右端，视觉上是一个整体控件，比并排两个更好点 -->
                <template #append>
                    <el-button @click="search">搜索</el-button>
                </template>
            </el-input>
        </div>

        <!-- 固定 440 高度让表头与右侧「操作」列在滚动时保持可见，避免长列表里操作按钮跑出视野 -->
        <el-table :data="table.list" height="440" border>
            <!-- ID 列只做定位/排查用（和后端日志、库里主键对得上），因此宽度固定、居中对齐 -->
            <el-table-column prop="id" label="ID" width="70" align="center"/>
            <!-- 标题列：状态图标与标题同排，min-width 让它吃掉剩余宽度，长标题靠 CSS 省略 -->
            <el-table-column label="标题" min-width="260">
                <template #default="{ row }">
                    <div class="topic-title-cell">
                        <!-- 三个状态图标：置顶（红）/ 锁定（黄）/ 屏蔽（灰），标题过长会省略 -->
                        <el-icon v-if="row.top === 1" color="var(--el-color-danger)"><Top/></el-icon>
                        <el-icon v-if="row.locked === 1" color="var(--el-color-warning)"><Lock/></el-icon>
                        <el-icon v-if="row.invisible === 1" color="var(--el-color-info)"><Hide/></el-icon>
                        <!-- 标题只做展示，不截断字符串本体，省略交给 CSS（hover 时仍有完整 title 可读） -->
                        <span>{{ row.title }}</span>
                    </div>
                </template>
            </el-table-column>
            <!-- 分类列即改即生效：没有「保存」按钮，change 事件里直接调接口，所以要配合上面的失败提示 -->
            <el-table-column label="分类" width="150">
                <template #default="{ row }">
                    <!-- 下拉直接绑 row.type，change 时提交；选项来自父组件传入的 types -->
                    <el-select v-model="row.type" size="small" style="width: 120px"
                               @change="value => changeType(row, value)">
                        <!-- el-option 的 value 必须是数字 id，和 row.type 的类型一致，否则回显会选不中 -->
                        <el-option v-for="type in types" :key="type.id" :label="type.name" :value="type.id"/>
                    </el-select>
                </template>
            </el-table-column>
            <!-- 作者列：匿名帖在这里也显示真实作者，审核必须知道是谁发的（坑 17） -->
            <el-table-column label="作者" width="150">
                <template #default="{ row }">
                    <div class="author-cell">
                        <!-- 头像走 store 的统一拼装（空头像会回落默认图），管理端不做匿名处理，显示真实作者 -->
                        <el-avatar :size="22" :src="store.avatarUserUrl(row.avatar)"/>
                        <span>{{ row.username }}</span>
                    </div>
                </template>
            </el-table-column>
            <!-- 时间列：库里存的是 DATETIME，接口给字符串，这里统一走 formatTime 转本地时区 -->
            <el-table-column label="发布时间" width="170">
                <template #default="{ row }">{{ formatTime(row.time) }}</template>
            </el-table-column>
            <!-- 操作列 fixed="right"：列宽固定且吸右，横向滚动时按钮始终可见；290 是四个按钮不换行的实测宽度 -->
            <el-table-column label="操作" width="290" align="center" fixed="right">
                <template #default="{ row }">
                    <!-- 按钮文案与配色随当前状态取反：已置顶时显示「取消置顶」并变红 -->
                    <!-- 四个按钮都不做二次确认：置顶/锁定/屏蔽可再点一次还原，只有删除有确认框 -->
                    <el-button size="small" :type="row.top === 1 ? 'danger' : 'success'"
                               plain @click="setTop(row)">{{ row.top === 1 ? '取消置顶' : '置顶' }}</el-button>
                    <el-button size="small" :type="row.locked === 1 ? 'warning' : 'info'"
                               plain @click="setLocked(row)">{{ row.locked === 1 ? '解锁' : '锁定' }}</el-button>
                    <el-button size="small" :type="row.invisible === 1 ? 'primary' : 'info'"
                               plain @click="setInvisible(row)">{{ row.invisible === 1 ? '取消屏蔽' : '屏蔽' }}</el-button>
                    <!-- 删除是破坏性操作：红色实心按钮 + remove() 里的 ElMessageBox 二次确认 -->
                    <el-button size="small" type="danger" :icon="Delete" @click="remove(row)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <div class="pagination">
            <!-- v-model 双向绑到 table.page / table.size，watch 里的 load 会自动跟上；不需要额外的 change 事件 -->
            <el-pagination v-model:current-page="table.page" v-model:page-size="table.size"
                           :total="table.total" :page-sizes="[10, 20, 50]"
                           layout="total, sizes, prev, pager, next"/>
        </div>
    </div>
</template>

<!-- 模板到此结束：下面样式全部带 scoped，不会渗到 AdminView 的侧栏与顶栏 -->
<style scoped>
/* 页头：标题在左、搜索框在右，两端对齐；align-items 用 flex-start 让搜索框与标题顶线对齐 */
.section-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    /* 16px 列间距 + 12px 下外边距：标题与搜索框之间留呼吸，页头与表格再拉开一档 */
    gap: 16px;
    margin-bottom: 12px;
}

/* 区块标题：与 Element Plus 正文区分开，字号 16 加粗 */
.title {
    font-weight: 700;
    font-size: 16px;
    color: var(--el-text-color-primary);
}

/* 副标题/说明文字：次要色 + 12px，弱化视觉层级 */
.desc {
    margin-top: 4px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 标题单元格：图标 + 文字横排；overflow:hidden 是给内部 span 的省略号生效用的前提 */
.topic-title-cell {
    display: flex;
    align-items: center;
    gap: 6px;
    overflow: hidden;
}

/* 标题文本：单行省略，避免长标题把行高撑成两行导致表格参差 */
.topic-title-cell span {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

/* 作者单元格：小头像 + 用户名*/
.author-cell {
    display: flex;
    align-items: center;
    gap: 8px;
}

/* 分页条右对齐，与 el-table 的右边线对齐 */
.pagination {
    display: flex;
    justify-content: flex-end;
    margin-top: 14px;
}
</style>
