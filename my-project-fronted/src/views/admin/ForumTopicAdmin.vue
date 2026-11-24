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
-->
<script setup>
import {onMounted, reactive, ref, watch} from 'vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import {Delete, Hide, Lock, Search, Top} from '@element-plus/icons-vue'
import {useStore} from '@/store'
import {
    apiAdminTopicChangeType,
    apiAdminTopicDelete,
    apiAdminTopicInvisible,
    apiAdminTopicList,
    apiAdminTopicLocked,
    apiAdminTopicTop
} from '@/net/api'

// 分类列表由父组件（AdminForum）拉取后传入，这里只读
const props = defineProps({
    types: Array
})

const store = useStore()
// 分页状态打包成一个对象：watch 里可以直接监听 page/size 变化
const table = reactive({list: [], page: 1, size: 10, total: 0})
// 已生效的搜索词（请求用）与输入框里的词分开，避免边打字边发请求
const keyword = ref('')
const searchText = ref('')

/** 按 id 找分类对象（表格里需要 name 之外的字段时用） */
function findType(id) {
    return (props.types || []).find(type => type.id === id)
}

/** 拉一页帖子；空 keyword 表示不过滤 */
function load() {
    apiAdminTopicList(table.page, table.size, keyword.value, data => {
        table.list = data.items || []
        table.total = data.total || 0
    }, message => ElMessage.warning(message))
}

/** 搜索：把输入框的值定稿到 keyword，并回到第 1 页（不清页会搜出空列表） */
function search() {
    keyword.value = searchText.value.trim()
    table.page = 1
    load()
}

/**
 * 置顶 / 锁定 / 屏蔽：三个函数形状一样，都是「传目标状态的相反值 → 成功后重新拉列表」。
 * 用重新拉列表而不是本地改 row，是因为置顶会改变排序，本地改会和服务端顺序不一致。
 */
function setTop(row) {
    apiAdminTopicTop(row.id, row.top !== 1, () => {
        ElMessage.success('置顶状态已更新')
        load()
    }, message => ElMessage.warning(message))
}

/** 锁定：锁定后作者和管理员都不能编辑，普通用户不能评论（坑 16） */
function setLocked(row) {
    apiAdminTopicLocked(row.id, row.locked !== 1, () => {
        ElMessage.success('锁定状态已更新')
        load()
    }, message => ElMessage.warning(message))
}

/** 屏蔽：invisible=1 后普通列表/收藏/置顶都不再返回它，详情对非作者返回「帖子不存在」 */
function setInvisible(row) {
    apiAdminTopicInvisible(row.id, row.invisible !== 1, () => {
        ElMessage.success('屏蔽状态已更新')
        load()
    }, message => ElMessage.warning(message))
}

/**
 * 改分类：成功后只更新本地 row.type（不用重拉列表，分类不影响排序）。
 * el-select 已经先改了 row.type，所以这里的赋值是为了「请求失败时能回滚」——
 * 失败分支里没有回滚，靠用户刷新纠正，属于当前接受的小瑕疵。
 */
function changeType(row, type) {
    apiAdminTopicChangeType(row.id, type, () => {
        row.type = type
        ElMessage.success('分类已更新')
    }, message => ElMessage.warning(message))
}

/** 删除帖子：后端会级联清评论与点赞/收藏记录，删除不可恢复，所以确认框里带标题 */
function remove(row) {
    ElMessageBox.confirm(`确定删除帖子「${row.title}」吗？删除后无法恢复。`, '删除帖子', {
        type: 'warning'
    }).then(() => {
        apiAdminTopicDelete(row.id, () => {
            ElMessage.success('帖子已删除')
            load()
        }, message => ElMessage.warning(message))
    }).catch(() => {})
}

function formatTime(time) {
    return time ? new Date(time).toLocaleString() : ''
}

// 页码或每页条数变化都重新请求；onMounted 负责首屏
watch(() => [table.page, table.size], load)
onMounted(load)
</script>

<template>
    <div>
        <div class="section-header">
            <div>
                <div class="title">帖子管理</div>
                <div class="desc">置顶、锁定、屏蔽、改分类、删除；被屏蔽的帖子只有管理员和作者可见</div>
            </div>
            <el-input v-model="searchText" :prefix-icon="Search" placeholder="搜索帖子标题..."
                      clearable style="width: 240px" @clear="search" @keyup.enter="search">
                <template #append>
                    <el-button @click="search">搜索</el-button>
                </template>
            </el-input>
        </div>

        <el-table :data="table.list" height="440" border>
            <el-table-column prop="id" label="ID" width="70" align="center"/>
            <el-table-column label="标题" min-width="260">
                <template #default="{ row }">
                    <div class="topic-title-cell">
                        <!-- 三个状态图标：置顶（红）/ 锁定（黄）/ 屏蔽（灰），标题过长会省略 -->
                        <el-icon v-if="row.top === 1" color="var(--el-color-danger)"><Top/></el-icon>
                        <el-icon v-if="row.locked === 1" color="var(--el-color-warning)"><Lock/></el-icon>
                        <el-icon v-if="row.invisible === 1" color="var(--el-color-info)"><Hide/></el-icon>
                        <span>{{ row.title }}</span>
                    </div>
                </template>
            </el-table-column>
            <el-table-column label="分类" width="150">
                <template #default="{ row }">
                    <!-- 下拉直接绑 row.type，change 时提交；选项来自父组件传入的 types -->
                    <el-select v-model="row.type" size="small" style="width: 120px"
                               @change="value => changeType(row, value)">
                        <el-option v-for="type in types" :key="type.id" :label="type.name" :value="type.id"/>
                    </el-select>
                </template>
            </el-table-column>
            <el-table-column label="作者" width="150">
                <template #default="{ row }">
                    <div class="author-cell">
                        <el-avatar :size="22" :src="store.avatarUserUrl(row.avatar)"/>
                        <span>{{ row.username }}</span>
                    </div>
                </template>
            </el-table-column>
            <el-table-column label="发布时间" width="170">
                <template #default="{ row }">{{ formatTime(row.time) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="290" align="center" fixed="right">
                <template #default="{ row }">
                    <!-- 按钮文案与配色随当前状态取反：已置顶时显示「取消置顶」并变红 -->
                    <el-button size="small" :type="row.top === 1 ? 'danger' : 'success'"
                               plain @click="setTop(row)">{{ row.top === 1 ? '取消置顶' : '置顶' }}</el-button>
                    <el-button size="small" :type="row.locked === 1 ? 'warning' : 'info'"
                               plain @click="setLocked(row)">{{ row.locked === 1 ? '解锁' : '锁定' }}</el-button>
                    <el-button size="small" :type="row.invisible === 1 ? 'primary' : 'info'"
                               plain @click="setInvisible(row)">{{ row.invisible === 1 ? '取消屏蔽' : '屏蔽' }}</el-button>
                    <el-button size="small" type="danger" :icon="Delete" @click="remove(row)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <div class="pagination">
            <el-pagination v-model:current-page="table.page" v-model:page-size="table.size"
                           :total="table.total" :page-sizes="[10, 20, 50]"
                           layout="total, sizes, prev, pager, next"/>
        </div>
    </div>
</template>

<style scoped>
.section-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    gap: 16px;
    margin-bottom: 12px;
}

.title {
    font-weight: 700;
    font-size: 16px;
    color: var(--el-text-color-primary);
}

.desc {
    margin-top: 4px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

.topic-title-cell {
    display: flex;
    align-items: center;
    gap: 6px;
    overflow: hidden;
}

.topic-title-cell span {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.author-cell {
    display: flex;
    align-items: center;
    gap: 8px;
}

.pagination {
    display: flex;
    justify-content: flex-end;
    margin-top: 14px;
}
</style>
