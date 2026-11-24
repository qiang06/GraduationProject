<!--
  管理后台 · 用户管理（对应 /api/admin/user/**，需要 ROLE_admin）。
  - 列表：GET /api/admin/user/list?page=&size=&keyword=，keyword 同时匹配用户名与邮箱。
  - 编辑：POST /api/admin/user/save，body 只有 {id, role, mute, banned}；
    后端禁止封禁/降级「当前登录的管理员」，所以操作对象是自己时会有 400 提示。
  - 改密：POST /api/admin/user/change-password，body {id, newPassword}，长度 6-20 位由后端 VO 校验。
  - 权限即时生效：JwtAuthorizeFilter 每个请求都用 db_account.role 重建权限（AGENTS.md 坑 15），
    所以改完角色只需对方刷新一次页面，不需要重新登录；禁言只挡写操作，封禁连已登录会话一起掐掉（坑 19）。
-->
<script setup>
import {onMounted, reactive, ref, watch} from 'vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import {EditPen, Search, Unlock} from '@element-plus/icons-vue'
import {useStore} from '@/store'
import {apiAdminUserList, apiAdminUserPassword, apiAdminUserSave} from '@/net/api'

const store = useStore()
// table 用 reactive 是为了让 el-pagination 的 v-model 直接改 page/size 后能被 watch 到
const table = reactive({list: [], page: 1, size: 10, total: 0})
const keyword = ref('')      // 已生效的搜索词（真正发给后端的）
const searchText = ref('')   // 输入框里的实时文本，回车/点搜索才同步到 keyword
const dialog = reactive({visible: false, form: {}})

/** 按当前页码/每页条数/关键词拉用户列表 */
function load() {
    apiAdminUserList(table.page, table.size, keyword.value, data => {
        table.list = data.items || []
        table.total = data.total || 0
    }, message => ElMessage.warning(message))
}

/** 搜索一律回到第一页，否则可能停在一个已不存在的页码上看到空列表 */
function search() {
    keyword.value = searchText.value.trim()
    table.page = 1
    load()
}

/** 打开编辑弹窗：只把可编辑字段拷出来，并记住原角色（保存后据此决定提示语） */
function openEdit(row) {
    dialog.form = {
        id: row.id,
        username: row.username,
        role: row.role,
        // 记住原角色，保存后好判断要不要提示「刷新即生效」
        originalRole: row.role,
        mute: !!row.mute,
        banned: !!row.banned
    }
    dialog.visible = true
}

/** 保存角色 / 禁言 / 封禁三项（用户名不可改，只做展示） */
function save() {
    const roleChanged = dialog.form.role !== dialog.form.originalRole
    apiAdminUserSave({
        id: dialog.form.id,
        role: dialog.form.role,
        mute: dialog.form.mute,
        banned: dialog.form.banned
    }, () => {
        // 角色/封禁都由后端按数据库实时鉴权，对方不需要重新登录，刷新一次页面即可
        ElMessage.success(roleChanged ? '保存成功，该用户刷新页面后即按新角色生效' : '保存成功')
        dialog.visible = false
        load()
    }, message => ElMessage.warning(message))
}

/** 改密：用 ElMessageBox.prompt 收新密码，前端只做 6-20 位长度校验，规则的真源在后端 VO 注解 */
function changePassword(row) {
    ElMessageBox.prompt(`修改用户「${row.username}」的密码`, '修改密码', {
        inputPattern: /^.{6,20}$/,
        inputErrorMessage: '密码长度必须在 6-20 位',
        confirmButtonText: '确定',
        cancelButtonText: '取消'
    }).then(({value}) => {
        apiAdminUserPassword(row.id, value, () => ElMessage.success('密码已修改'), message => ElMessage.warning(message))
    }).catch(() => {})
}

/** 状态文案：mute（禁言）与 banned（封禁）可能同时为真，分开显示便于核对 */
function statusText(row) {
    if (row.mute && row.banned) return '禁言 + 封禁'
    if (row.mute) return '禁言'
    if (row.banned) return '封禁'
    return '正常'
}

/** 后端返回的是 ISO 时间字符串（registerTime），这里交给浏览器本地化 */
function formatTime(time) {
    return time ? new Date(time).toLocaleString() : ''
}

// 翻页 / 改每页条数自动重拉；首屏 onMounted 拉一次
watch(() => [table.page, table.size], load)
onMounted(load)
</script>

<template>
    <div>
        <div class="section-header">
            <div>
                <div class="title">用户管理</div>
                <div class="desc">禁言只限制发帖/评论；封禁会让用户立即无法访问（含已登录的会话）。角色和封禁都按数据库实时生效，对方刷新页面即可，不需要重新登录。不能封禁或降级当前登录的管理员。</div>
            </div>
            <el-input v-model="searchText" :prefix-icon="Search" placeholder="搜索用户名/邮箱..."
                      clearable style="width: 260px" @clear="search" @keyup.enter="search">
                <template #append>
                    <el-button @click="search">搜索</el-button>
                </template>
            </el-input>
        </div>

        <el-table :data="table.list" height="440" border>
            <el-table-column prop="id" label="ID" width="70" align="center"/>
            <el-table-column label="用户" width="200">
                <template #default="{ row }">
                    <div class="user-cell">
                        <el-avatar :size="26" :src="store.avatarUserUrl(row.avatar)"/>
                        <span>{{ row.username }}</span>
                    </div>
                </template>
            </el-table-column>
            <el-table-column prop="email" label="邮箱" min-width="200" show-overflow-tooltip/>
            <el-table-column label="角色" width="100" align="center">
                <template #default="{ row }">
                    <el-tag :type="row.role === 'admin' ? 'danger' : 'info'" size="small">
                        {{ row.role === 'admin' ? '管理员' : '普通用户' }}
                    </el-tag>
                </template>
            </el-table-column>
            <el-table-column label="状态" width="120" align="center">
                <template #default="{ row }">
                    <el-tag v-if="row.mute || row.banned" type="warning" size="small">{{ statusText(row) }}</el-tag>
                    <span v-else>正常</span>
                </template>
            </el-table-column>
            <el-table-column label="注册时间" width="170">
                <template #default="{ row }">{{ formatTime(row.registerTime) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="190" align="center">
                <template #default="{ row }">
                    <el-button size="small" type="primary" :icon="EditPen" plain @click="openEdit(row)">编辑</el-button>
                    <el-button size="small" type="warning" :icon="Unlock" @click="changePassword(row)">改密</el-button>
                </template>
            </el-table-column>
        </el-table>

        <div class="pagination">
            <el-pagination v-model:current-page="table.page" v-model:page-size="table.size"
                           :total="table.total" :page-sizes="[10, 20, 50]"
                           layout="total, sizes, prev, pager, next"/>
        </div>

        <el-dialog v-model="dialog.visible" title="编辑用户" width="420px">
            <el-form label-position="top">
                <el-form-item label="用户名">
                    <el-input :model-value="dialog.form.username" disabled/>
                </el-form-item>
                <el-form-item label="角色">
                    <el-select v-model="dialog.form.role" style="width: 100%">
                        <el-option label="普通用户" value="user"/>
                        <el-option label="管理员" value="admin"/>
                    </el-select>
                </el-form-item>
                <el-form-item label="禁言（不能发帖/评论）">
                    <el-switch v-model="dialog.form.mute"/>
                </el-form-item>
                <el-form-item label="封禁（不能登录）">
                    <el-switch v-model="dialog.form.banned"/>
                </el-form-item>
            </el-form>
            <template #footer>
                <el-button @click="dialog.visible = false">取消</el-button>
                <el-button type="primary" @click="save">保存</el-button>
            </template>
        </el-dialog>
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

.user-cell {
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
