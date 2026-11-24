<!--
  管理后台 → 校园服务 → 通知管理。
  数据库里是 db_notice，管理员在这里做完整的增删改查 + 置顶，用户在 /index/notices 只读。
  字段约定：category 是**字符串枚举**（教务/考试/选课/其他，DB 里直接存中文），
  和论坛分类（db_topic_type 有独立表 + id）不一样，所以这里的下拉是写死的常量数组。
  置顶接口参数是 {id, top}（注意论坛那边是 {tid, status}，两个模块命名不统一是历史遗留，别照抄）。
  正文富文本和论坛公告一样：入库过 ContentSanitizer，判空按纯文本（空标签不算内容）。
-->
<script setup>
import {onMounted, reactive, ref} from 'vue'
import {Delete, Edit, Plus} from '@element-plus/icons-vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import RichTextEditor from '@/components/RichTextEditor.vue'
import {
    apiAdminCampusNoticeDelete,
    apiAdminCampusNoticeSave,
    apiAdminCampusNotices,
    apiAdminCampusNoticeTop
} from '@/net/api'

// 通知分类：字符串枚举，必须与后端 NoticeSaveVO 的取值保持一致
const categories = ['教务', '考试', '选课', '其他']
const list = ref([])
const loading = ref(false)
const page = ref(1)
const pageSize = 10
const total = ref(0)
const keyword = ref('')
// 空串 = 不按分类过滤（el-select 的 clearable 会把它清成 ''）
const category = ref('')
const dialog = ref(false)
const saving = ref(false)

// 表单：top 用布尔方便 el-switch，提交给后端时后端按 0/1 存
const form = reactive({
    id: null,
    title: '',
    category: '教务',
    content: '',
    top: false,
    publisher: '教务处'
})

/** 分页查询；只把非空条件拼进参数，空串会让后端按「等于空」处理 */
function load(target = 1) {
    loading.value = true
    page.value = target
    const params = {page: String(target), size: String(pageSize)}
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    if (category.value) params.category = category.value
    apiAdminCampusNotices(params, data => {
        list.value = data.items || []
        total.value = Number(data.total || 0)
        loading.value = false
    }, message => {
        loading.value = false
        ElMessage.warning(message)
    })
}

/** 打开「发布通知」：整份表单重置为默认值（id=null 表示新增） */
function openAdd() {
    Object.assign(form, {
        id: null,
        title: '',
        category: '教务',
        content: '',
        top: false,
        publisher: '教务处'
    })
    dialog.value = true
}

/**
 * 打开「编辑通知」。
 * 逐字段显式赋值而不是 Object.assign(form, row)：列表接口返回的行不含 content，
 * 直接合并会丢掉正文；同时把 top 从 0/1 转成布尔给 el-switch 用。
 */
function openEdit(row) {
    Object.assign(form, {
        id: row.id,
        title: row.title,
        category: row.category,
        content: row.content || '',
        top: row.top === 1,
        publisher: row.publisher || '教务处'
    })
    dialog.value = true
}

/**
 * 保存（新增/更新同一个接口，靠 id 区分）。
 * 正文判空要去掉标签：Quill 的空文档是 `<p><br></p>`，不处理会被当成有内容提交。
 * 保存后留在当前页（page.value），避免编辑第 2 页的通知后被弹回第 1 页。
 */
function save() {
    if (!form.title.trim()) {
        ElMessage.warning('请填写通知标题')
        return
    }
    if (!form.content || !form.content.replace(/<[^>]+>/g, '').trim()) {
        ElMessage.warning('请填写通知正文')
        return
    }
    saving.value = true
    apiAdminCampusNoticeSave({...form, id: form.id || null}, () => {
        saving.value = false
        dialog.value = false
        ElMessage.success(form.id ? '通知已更新' : '通知已发布')
        load(page.value)
    }, message => {
        saving.value = false
        ElMessage.warning(message)
    })
}

/**
 * 置顶开关。
 * el-switch 用的是 :model-value 单向绑定（不是 v-model），所以必须等接口成功后再把
 * row.top 改成 1/0 —— 否则请求失败时开关会先跳过去，界面和库里不一致。
 */
function toggleTop(row, value) {
    apiAdminCampusNoticeTop(row.id, value, () => {
        row.top = value ? 1 : 0
        ElMessage.success(value ? '已置顶' : '已取消置顶')
    }, message => ElMessage.warning(message))
}

/** 删除通知：删的是当前页最后一条时页码退一格，避免停在空页 */
function remove(id) {
    ElMessageBox.confirm('确定删除这条通知吗？', '删除通知', {
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        type: 'warning'
    }).then(() => {
        apiAdminCampusNoticeDelete(id, () => {
            ElMessage.success('已删除')
            if (list.value.length === 1 && page.value > 1) page.value--
            load(page.value)
        }, message => ElMessage.warning(message))
    }).catch(() => {})
}

/** 格式化成「YYYY-MM-DD HH:mm」，与用户端列表/详情保持一致 */
function formatTime(time) {
    if (!time) return ''
    const d = new Date(time)
    const pad = n => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

onMounted(() => load(1))
</script>

<template>
    <div>
        <div class="toolbar">
            <!-- 搜索框只按标题匹配（后端 keyword 只查 title）；回车或清空都立刻重查 -->
            <el-input v-model="keyword" placeholder="搜索标题..." clearable style="width: 220px"
                      @keyup.enter="load(1)" @clear="load(1)"/>
            <!-- 分类切换后回到第 1 页 -->
            <el-select v-model="category" placeholder="全部分类" clearable style="width: 140px" @change="load(1)">
                <el-option v-for="item in categories" :key="item" :label="item" :value="item"/>
            </el-select>
            <el-button @click="load(1)">查询</el-button>
            <el-button type="primary" :icon="Plus" @click="openAdd">发布通知</el-button>
        </div>

        <el-table :data="list" v-loading="loading" border stripe>
            <el-table-column prop="id" label="ID" width="70"/>
            <el-table-column prop="title" label="标题" min-width="260" show-overflow-tooltip/>
            <el-table-column prop="category" label="分类" width="90"/>
            <el-table-column label="置顶" width="80">
                <template #default="{row}">
                    <!-- 单向绑定（:model-value）+ 手动提交，见 toggleTop() 的注释 -->
                    <el-switch :model-value="row.top === 1" @change="value => toggleTop(row, value)"/>
                </template>
            </el-table-column>
            <el-table-column prop="publisher" label="发布人" width="120"/>
            <el-table-column label="发布时间" width="160">
                <template #default="{row}">{{ formatTime(row.publishTime) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="150" fixed="right">
                <template #default="{row}">
                    <el-button link type="primary" :icon="Edit" @click="openEdit(row)">编辑</el-button>
                    <el-button link type="danger" :icon="Delete" @click="remove(row.id)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <div class="pager">
            <el-pagination v-model:current-page="page" :page-size="pageSize" :total="total"
                           layout="total, prev, pager, next" background @current-change="load"/>
        </div>

        <!-- destroy-on-close：每次打开都重建 RichTextEditor，避免上一次的正文/工具栏状态残留 -->
        <el-dialog v-model="dialog" :title="form.id ? '编辑通知' : '发布通知'" width="860px"
                   :close-on-click-modal="false" destroy-on-close>
            <el-form label-width="80px">
                <el-form-item label="标题" required>
                    <el-input v-model="form.title" maxlength="120" placeholder="通知标题"/>
                </el-form-item>
                <div class="form-row">
                    <el-form-item label="分类" required>
                        <el-select v-model="form.category" style="width: 160px">
                            <el-option v-for="item in categories" :key="item" :label="item" :value="item"/>
                        </el-select>
                    </el-form-item>
                    <el-form-item label="发布人">
                        <el-input v-model="form.publisher" maxlength="50" style="width: 180px"/>
                    </el-form-item>
                    <el-form-item label="置顶">
                        <el-switch v-model="form.top"/>
                    </el-form-item>
                </div>
                <el-form-item label="正文" required>
                    <!-- 富文本：图片上传走 utils/quillSetup.js 的 createImageUploader() -->
                    <rich-text-editor v-model="form.content" :height="300" placeholder="请输入通知正文..."/>
                </el-form-item>
            </el-form>
            <template #footer>
                <el-button @click="dialog = false">取消</el-button>
                <el-button type="primary" :loading="saving" @click="save">保存</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<style scoped>
.toolbar {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
    margin-bottom: 12px;
}

.form-row {
    display: flex;
    align-items: flex-start;
    gap: 10px;
}

.pager {
    display: flex;
    justify-content: flex-end;
    margin-top: 14px;
}
</style>
