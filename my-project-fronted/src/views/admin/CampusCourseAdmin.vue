<!--
  管理后台 → 校园服务 → 课程表。
  只读 + 删除：课程属于用户个人（db_course.uid），管理员不替学生改课表（AGENTS.md 坑 24 的设计取舍）。
  列表带 username，管理员只能通过搜索姓名/课程名判断是谁的课；
  删除走 POST /api/admin/campus/courses/delete，前端不做二次确认以外的校验。
  实现要点：课程是一周内的固定格子（weekday 1-7 + 起止节次），表格里不做周视图渲染，
  只按行展示，真正的网格排版在用户端 ScheduleView.vue，两处不要互相抄样式。
  坑：page 是 ref，但 el-pagination 的 @current-change 会把新页码当参数回调，
  所以 load(target) 既给按钮「查询」用（显式传 1），也给分页器用（传它自己的页码）。
-->
<script setup>
import {onMounted, ref} from 'vue'
import {Delete} from '@element-plus/icons-vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import {apiAdminCampusCourseDelete, apiAdminCampusCourses} from '@/net/api'

// 下标 0 留空串：后端 weekday 是 1-7，直接用数字当索引比 find 更省事
const weekdays = ['', '周一', '周二', '周三', '周四', '周五', '周六', '周日']
const list = ref([])        // 当前页课程行，元素含 id/username/name/teacher/location/weekday/startSection/endSection/weeks
const loading = ref(false)  // 表格 v-loading 开关，请求未返回时挡住重复点击
const page = ref(1)         // 当前页码，与 el-pagination 双向绑定
const pageSize = 10         // 每页条数写死 10：管理端删课场景不需要可选条数，少一个交互状态
const total = ref(0)        // 总条数，来自后端 data.total，决定分页器页数
const keyword = ref('')     // 搜索词，同时匹配课程名/教师/地点/用户名（匹配规则由后端 SQL 决定）

/** 分页查询全部用户的课程；keyword 同时匹配课程名/教师/地点/用户名（由后端决定） */
function load(target = 1) {
    // 先开 loading 再发请求：期间表格有遮罩，避免管理员对着上一次的数据误点删除
    loading.value = true
    // 立即把页码同步成本次请求的页，防止请求失败时页码停留在旧值造成「翻页无效」的错觉
    page.value = target
    // URLSearchParams 会把所有值转成字符串，这里显式 String() 只是让意图明确、不依赖隐式转换
    const params = {page: String(target), size: String(pageSize)}
    // 空关键词不拼进 query：后端把空串当成「无筛选」，但少传一个参数能让缓存/日志更干净
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    apiAdminCampusCourses(params, data => {
        // items 空结果时可能为 null，兜底空数组，否则 el-table 的 data 类型不对
        list.value = data.items || []
        // Number() 包一层：后端 total 是数字，但保险起见统一成数值，分页器算页数才不会得到 NaN
        total.value = Number(data.total || 0)
        // 成功回调里手动关 loading，因为要等赋值完成后才收起遮罩
        loading.value = false
    }, message => {
        // 失败也要关 loading，否则遮罩会一直挂着，整个表格变成不可操作
        loading.value = false
        // 用 warning 而不是 error：4xx 业务错误（比如参数不合法）不值得弹红色错误框
        ElMessage.warning(message)
    })
}

/**
 * 删除课程（管理员权限）。
 * 删的是当前页唯一一条且不在第一页时，先把页码退一格再刷新，
 * 否则会出现「删完停在空白页」的观感问题。
 */
function remove(id) {
    // 二次确认：删课的 payload 只有一个 id，误点无法撤销，必须挡一下
    ElMessageBox.confirm('确定删除这门课程吗？', '删除课程', {
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        type: 'warning'
    }).then(() => {
        // 只传 id：管理端删课不做归属校验，后端按 id 直接删
        apiAdminCampusCourseDelete(id, () => {
            // 成功提示放在刷新之前，避免刷新失败时用户看不到「已删除」而重复点
            ElMessage.success('已删除')
            // 本页只有这一条且不是第一页：退一页，否则刷新后会是空页
            if (list.value.length === 1 && page.value > 1) page.value--
            // 用当前页码重拉；page.value 可能刚被减过，所以一定要读它而不是用闭包里的旧值
            load(page.value)
        }, message => ElMessage.warning(message))
    }).catch(() => {})   // 取消删除走 reject，静默吞掉，避免控制台出现未处理的 Promise 拒绝
}

// 首次进入就拉第一页；不用 watch，因为本页只有「查询/翻页」两种显式触发方式
onMounted(() => load(1))
</script>

<template>
    <div>
        <!-- 工具栏：搜索框 + 查询按钮 + 一句设计说明 -->
        <div class="toolbar">
            <!-- 回车与清空都回第一页重查：清空后结果集变大，停在第 N 页没有意义 -->
            <el-input v-model="keyword" placeholder="搜索课程/教师/地点..." clearable style="width: 260px"
                      @keyup.enter="load(1)" @clear="load(1)"/>
            <!-- 与回车等价，方便不习惯键盘的管理员直接点 -->
            <el-button @click="load(1)">查询</el-button>
            <!-- 把设计取舍写在界面上，避免答辩时被问「为什么不能编辑」 -->
            <span class="hint">管理员只查看和删除课程，不替用户修改课表</span>
        </div>

        <!-- 课程表格：v-loading 绑 loading，stripe 隔行变色便于横向读取一行 9 列 -->
        <el-table :data="list" v-loading="loading" border stripe>
            <el-table-column prop="id" label="ID" width="70"/>
            <!-- 用户列：只有用户名，管理员据此判断课程归属（后端 join db_account 得到） -->
            <el-table-column prop="username" label="用户" width="130"/>
            <!-- 课程名不设固定宽度，用 min-width 让它吃掉剩余空间，长课名不至于被截断 -->
            <el-table-column prop="name" label="课程" min-width="150"/>
            <el-table-column prop="teacher" label="教师" width="110"/>
            <el-table-column prop="location" label="地点" width="130"/>
            <!-- 星期列：weekday 是 1-7 的数字，用 weekdays 数组做映射，0 号位空串只是占位 -->
            <el-table-column label="星期" width="80">
                <template #default="{row}">{{ weekdays[row.weekday] }}</template>
            </el-table-column>
            <!-- 节次列：把起止节次拼成「3-4 节」，比两列并排更省横向空间 -->
            <el-table-column label="节次" width="100">
                <template #default="{row}">{{ row.startSection }}-{{ row.endSection }} 节</template>
            </el-table-column>
            <!-- 周次列：后端存的是「1-16」这类字符串，原样展示，前端不解析 -->
            <el-table-column prop="weeks" label="周次" width="100"/>
            <!-- 操作列固定在右侧：表格窄时会出横向滚动条，删除按钮不能被滚出视野 -->
            <el-table-column label="操作" width="90" fixed="right">
                <template #default="{row}">
                    <!-- 只传 id：remove 内部还要二次确认，不需要整行数据 -->
                    <el-button link type="danger" :icon="Delete" @click="remove(row.id)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <!-- 分页：@current-change 直接把新页码传给 load，省略一次状态回读 -->
        <div class="pager">
            <el-pagination v-model:current-page="page" :page-size="pageSize" :total="total"
                           layout="total, prev, pager, next" background @current-change="load"/>
        </div>
    </div>
</template>

<style scoped>
/* 工具栏：一行内横向排布，垂直居中；底部留 12px 与表格隔开 */
.toolbar {
    display: flex;
    align-items: center;
    gap: 10px;
    margin-bottom: 12px;
}

/* 说明文字：次要色小字号，只做提示，不参与交互 */
.hint {
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 分页容器：靠右对齐；顶部留距，避免和表格最后一行贴在一起 */
.pager {
    display: flex;
    justify-content: flex-end;
    margin-top: 14px;
}
</style>
