<!--
  管理后台 · 用户管理（对应 /api/admin/user/**，需要 ROLE_admin）。
  - 列表：GET /api/admin/user/list?page=&size=&keyword=，keyword 同时匹配用户名与邮箱。
  - 编辑：POST /api/admin/user/save，body 只有 {id, role, mute, banned}；
    后端禁止封禁/降级「当前登录的管理员」，所以操作对象是自己时会有 400 提示。
  - 改密：POST /api/admin/user/change-password，body {id, newPassword}，长度 6-20 位由后端 VO 校验。
  - 权限即时生效：JwtAuthorizeFilter 每个请求都用 db_account.role 重建权限（AGENTS.md 坑 15），
    所以改完角色只需对方刷新一次页面，不需要重新登录；禁言只挡写操作，封禁连已登录会话一起掐掉（坑 19）。
  补充职责边界：本页只动「账号级」开关（role / mute / banned），
  不碰 db_account_details 与 db_account_privacy，资料与隐私由用户自己在 /index 下改。
  实现取舍：表格里的行对象是后端原样返回的 VO，编辑前一律深拷到 dialog.form，
  这样点「取消」或保存失败时列表里的行不会被改脏，不需要再拉一次接口来还原。
-->
<script setup>
import {onMounted, reactive, ref, watch} from 'vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import {EditPen, Search, Unlock} from '@element-plus/icons-vue'
import {useStore} from '@/store'
import {apiAdminUserList, apiAdminUserPassword, apiAdminUserSave} from '@/net/api'

// 全局 Pinia store：本页只用到 avatarUserUrl()，把 MinIO 相对路径拼成浏览器可访问的图片地址
const store = useStore()
// table 用 reactive 是为了让 el-pagination 的 v-model 直接改 page/size 后能被 watch 到
const table = reactive({list: [], page: 1, size: 10, total: 0})
const keyword = ref('')      // 已生效的搜索词（真正发给后端的）
const searchText = ref('')   // 输入框里的实时文本，回车/点搜索才同步到 keyword
const dialog = reactive({visible: false, form: {}})  // 编辑弹窗：visible 控开关，form 是拷贝出来的表单副本

/** 按当前页码/每页条数/关键词拉用户列表 */
function load() {
    // 三个入参分别来自 table 与 keyword，函数本身无参数，所以 watch / onMounted 都能直接引用
    apiAdminUserList(table.page, table.size, keyword.value, data => {
        // items 在空结果时可能是 null，兜底成空数组，避免 el-table 拿到非数组报错
        table.list = data.items || []
        // total 决定分页器页数；缺省填 0，否则 el-pagination 会算出 NaN
        table.total = data.total || 0
    }, message => ElMessage.warning(message))  // 失败只弹 toast，不清空 list：保留旧数据比白屏更好排查
}

/** 搜索一律回到第一页，否则可能停在一个已不存在的页码上看到空列表 */
function search() {
    // 把输入框实时文本落成生效关键词，trim 掉首尾空格，避免「admin」和「admin 」算两个搜索词
    keyword.value = searchText.value.trim()
    // 新关键词的结果集只会更小，旧页码大概率越界，所以页码强制归 1
    table.page = 1
    // 复用统一的分页加载函数，不再重复写一遍成功/失败回调
    load()
}

/** 打开编辑弹窗：只把可编辑字段拷出来，并记住原角色（保存后据此决定提示语） */
function openEdit(row) {
    // 整体替换 form 对象而不是在上面合并旧值，防止上一次编辑残留的 id 串到当前行
    dialog.form = {
        id: row.id,
        username: row.username,   // 用户名只用于弹窗里只读展示，后端不接受改名
        role: row.role,
        // 记住原角色，保存后好判断要不要提示「刷新即生效」
        originalRole: row.role,
        mute: !!row.mute,         // 后端返回 0/1，转布尔才能给 el-switch 双向绑定
        banned: !!row.banned
    }
    // 表单数据准备好再打开弹窗，避免先弹出空壳再闪一下内容
    dialog.visible = true
}

/** 保存角色 / 禁言 / 封禁三项（用户名不可改，只做展示） */
function save() {
    // 请求前先算角色有没有变：成功后 form 可能已被重置，那时再比就永远相等
    const roleChanged = dialog.form.role !== dialog.form.originalRole
    // 只提交 4 个可变字段：id 定位行，其余三个是后台允许改的开关
    apiAdminUserSave({
        id: dialog.form.id,
        role: dialog.form.role,
        mute: dialog.form.mute,
        banned: dialog.form.banned
    }, () => {
        // 角色/封禁都由后端按数据库实时鉴权，对方不需要重新登录，刷新一次页面即可
        ElMessage.success(roleChanged ? '保存成功，该用户刷新页面后即按新角色生效' : '保存成功')
        // 关弹窗放在成功回调里：失败时保持打开，管理员可以就地改完再试
        dialog.visible = false
        // 重新拉当前页，让角色/状态列显示库里的真实值，不靠本地 patch 猜
        load()
    }, message => ElMessage.warning(message))
}

/** 改密：用 ElMessageBox.prompt 收新密码，前端只做 6-20 位长度校验，规则的真源在后端 VO 注解 */
function changePassword(row) {
    ElMessageBox.prompt(`修改用户「${row.username}」的密码`, '修改密码', {
        // 这个选项对象是第三个参数：漏传它弹窗也能出来，但输入框没有 pattern，回车就能提交空密码
        inputPattern: /^.{6,20}$/,   // 只验长度：复杂度要求（若有）由后端负责，前端不重复实现一套
        inputErrorMessage: '密码长度必须在 6-20 位',
        confirmButtonText: '确定',
        cancelButtonText: '取消'
    }).then(({value}) => {
        // value 是新密码明文，只在闭包里活一瞬间，不写进组件状态，避免被 devtools 看到
        apiAdminUserPassword(row.id, value, () => ElMessage.success('密码已修改'), message => ElMessage.warning(message))
    }).catch(() => {})   // 点「取消」也走 reject，这里静默吞掉，否则控制台会报未处理的 Promise 拒绝
}

/** 状态文案：mute（禁言）与 banned（封禁）可能同时为真，分开显示便于核对 */
function statusText(row) {
    // 先判叠加态：禁言的人又被封禁，只看一个字段会误显示
    if (row.mute && row.banned) return '禁言 + 封禁'
    // 仅禁言：还能登录、浏览、点赞，但发帖/评论/删帖会返回 400
    if (row.mute) return '禁言'
    // 仅封禁：下一个请求就会被 JwtAuthorizeFilter 直接 403
    if (row.banned) return '封禁'
    // 两个开关都关：正常账号
    return '正常'
}

/** 后端返回的是 ISO 时间字符串（registerTime），这里交给浏览器本地化 */
function formatTime(time) {
    // 空值返回空串而不是当前时间，避免没填时间的行显示成「刚刚」
    return time ? new Date(time).toLocaleString() : ''
}

// 翻页 / 改每页条数自动重拉；首屏 onMounted 拉一次
watch(() => [table.page, table.size], load)
// 首屏加载：只在这里调一次，之后的翻页全部由上面的 watch 触发，不会重复请求
onMounted(load)
</script>

<template>
    <div>
        <!-- 页头：左标题 + 一句行为说明（答辩时被问「禁言和封禁差在哪」就靠这段解释），右搜索框 -->
        <div class="section-header">
            <div>
                <div class="title">用户管理</div>
                <div class="desc">禁言只限制发帖/评论；封禁会让用户立即无法访问（含已登录的会话）。角色和封禁都按数据库实时生效，对方刷新页面即可，不需要重新登录。不能封禁或降级当前登录的管理员。</div>
            </div>
            <!-- 搜索框绑 searchText（实时文本），回车或点「搜索」才通过 search() 落到 keyword -->
            <el-input v-model="searchText" :prefix-icon="Search" placeholder="搜索用户名/邮箱..."
                      clearable style="width: 260px" @clear="search" @keyup.enter="search">
                <!-- 尾部按钮：与回车等价，都走 search()（会先把页码归 1） -->
                <template #append>
                    <el-button @click="search">搜索</el-button>
                </template>
            </el-input>
        </div>

        <!-- 用户表格：固定 440 高度让表头吸顶，分页在表格外面 -->
        <el-table :data="table.list" height="440" border>
            <el-table-column prop="id" label="ID" width="70" align="center"/>
            <!-- 用户列：头像 + 用户名，头像地址经 store.avatarUserUrl 拼 baseURL -->
            <el-table-column label="用户" width="200">
                <template #default="{ row }">
                    <div class="user-cell">
                        <el-avatar :size="26" :src="store.avatarUserUrl(row.avatar)"/>
                        <!-- 头像固定 26px 是为了和 60px 行高不打架：再大就会把行撑高，表格密度明显变松 -->
                        <span>{{ row.username }}</span>
                    </div>
                </template>
            </el-table-column>
            <!-- 邮箱列：show-overflow-tooltip 让超长邮箱悬浮看全文，不撑破表格 -->
            <el-table-column prop="email" label="邮箱" min-width="200" show-overflow-tooltip/>
            <!-- 角色列：admin 用红色 danger 标签更醒目，其余一律按普通用户显示 -->
            <el-table-column label="角色" width="100" align="center">
                <template #default="{ row }">
                    <!-- 标签颜色只按 admin 二分：role 是后端枚举，出现别的值说明数据脏了，按普通用户显示更安全 -->
                    <el-tag :type="row.role === 'admin' ? 'danger' : 'info'" size="small">
                        {{ row.role === 'admin' ? '管理员' : '普通用户' }}
                    </el-tag>
                </template>
            </el-table-column>
            <!-- 状态列：两个开关任一为真就显示警告色标签，文案交给 statusText 组合 -->
            <el-table-column label="状态" width="120" align="center">
                <template #default="{ row }">
                    <el-tag v-if="row.mute || row.banned" type="warning" size="small">{{ statusText(row) }}</el-tag>
                    <span v-else>正常</span>
                </template>
            </el-table-column>
            <!-- 注册时间列：原始值是 ISO 串，经 formatTime 转成本地时区展示 -->
            <el-table-column label="注册时间" width="170">
                <template #default="{ row }">{{ formatTime(row.registerTime) }}</template>
            </el-table-column>
            <!-- 操作列：编辑（角色/禁言/封禁）与改密，两个入口都不离开本页 -->
            <el-table-column label="操作" width="190" align="center">
                <template #default="{ row }">
                    <!-- 两个按钮都把整行 row 传进去：弹窗与改密只需要 id 和 username，不必再按 id 查一次 -->
                    <el-button size="small" type="primary" :icon="EditPen" plain @click="openEdit(row)">编辑</el-button>
                    <el-button size="small" type="warning" :icon="Unlock" @click="changePassword(row)">改密</el-button>
                </template>
            </el-table-column>
        </el-table>

        <!-- 分页：current-page / page-size 直接 v-model 到 table，改动会被 watch 捕获后重拉 -->
        <div class="pagination">
            <el-pagination v-model:current-page="table.page" v-model:page-size="table.size"
                           :total="table.total" :page-sizes="[10, 20, 50]"
                           layout="total, sizes, prev, pager, next"/>
        </div>

        <!-- 编辑弹窗：改的是 dialog.form 副本，只有点「保存」才会发请求 -->
        <el-dialog v-model="dialog.visible" title="编辑用户" width="420px">
            <el-form label-position="top">
                <!-- 用户名只读展示：改名会影响登录凭据，后台不提供这个能力 -->
                <el-form-item label="用户名">
                    <el-input :model-value="dialog.form.username" disabled/>
                </el-form-item>
                <!-- 角色下拉：值只有 user / admin 两种，对应后端的 ROLE_user / ROLE_admin -->
                <el-form-item label="角色">
                    <el-select v-model="dialog.form.role" style="width: 100%">
                        <el-option label="普通用户" value="user"/>
                        <el-option label="管理员" value="admin"/>
                    </el-select>
                </el-form-item>
                <!-- 禁言开关：只挡写操作，读接口仍然放行 -->
                <el-form-item label="禁言（不能发帖/评论）">
                    <el-switch v-model="dialog.form.mute"/>
                </el-form-item>
                <!-- 封禁开关：登录直接 403，已登录的会话也在下一个请求被拦下 -->
                <el-form-item label="封禁（不能登录）">
                    <el-switch v-model="dialog.form.banned"/>
                </el-form-item>
            </el-form>
            <!-- 底部按钮：取消只关窗（副本丢弃），保存才提交 4 个字段 -->
            <template #footer>
                <el-button @click="dialog.visible = false">取消</el-button>
                <el-button type="primary" @click="save">保存</el-button>
                <!-- 取消只关窗：dialog.form 这份副本直接丢弃，下次打开会重新从行对象深拷贝 -->
            </template>
        </el-dialog>
    </div>
</template>

<style scoped>
/* 页头：左侧文案区可长可短，右侧搜索框固定 260px，用 flex 两端对齐 */
.section-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    /* 左列可能换行（那段禁言/封禁说明较长），用 flex-start 让搜索框始终贴在顶部，不跟着下沉 */
    gap: 16px;
    margin-bottom: 12px;
}

/* 区块标题：加粗放大，用 Element Plus 的主题变量取色，深色模式下自动跟随 */
.title {
    font-weight: 700;
    font-size: 16px;
    color: var(--el-text-color-primary);
}

/* 说明文字：次要色 + 小字号，弱化视觉权重，避免抢标题 */
.desc {
    margin-top: 4px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 用户单元格：头像与用户名横向居中排列，头像不是正方形时也不会错位 */
.user-cell {
    display: flex;
    align-items: center;
    gap: 8px;
}

/* 分页容器：靠右对齐，与表格右边界对齐；margin-top 与表格拉开一点距离 */
.pagination {
    display: flex;
    justify-content: flex-end;
    margin-top: 14px;
}
</style>
