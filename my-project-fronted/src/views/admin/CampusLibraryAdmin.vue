<!--
  管理后台 → 校园服务 → 图书馆（书目管理）。
  一本书有两条「能读」的路径，互不冲突：
  1) url —— 外部阅读链接（必须是 http/https，后端会校验），点了在新窗口打开；
  2) fileUrl / fileSize / fileType —— 站内阅读用的 PDF 或 EPUB，由本页上传到 MinIO，
     用户端走 /api/campus/library/{id}/file 分段读取（见 AGENTS.md 坑 26）。
  两套上传上限不同，别混：
  - 封面 → POST /api/image/cache，≤5MB（与全站图片一致），返回 MinIO 相对路径；
  - 电子书 → POST /api/admin/campus/library/file，≤50MB，返回 {path,size,type}，
    后端会验 PDF 的 %PDF- 魔数、EPUB 的 zip mimetype + 内嵌 .xhtml/.opf/.ncx 良构性
    （EpubValidator，坏书返回 400 并指出文件名与行号，见坑 28、33）。
  两个 el-upload 都直接吃后端返回的 RestBean 原文（on-success 里自己判 code），
  不是 axios 封装，所以 ~/net/api 里没有对应函数。
  注意：上传成功但点「取消」不会删 MinIO 上的对象，会留孤儿文件（当前接受的取舍，坑 29）。
-->
<script setup>
import {onMounted, reactive, ref} from 'vue'
import axios from 'axios'
import {Delete, Edit, Plus, UploadFilled} from '@element-plus/icons-vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import {accessHeader} from '@/net'
import {
    apiAdminCampusLibrary,
    apiAdminCampusLibraryDelete,
    apiAdminCampusLibrarySave
} from '@/net/api'

// 书目分类：字符串枚举，与 db_library_resource.category 存的值一致
const categories = ['专业', '文学', '考试', '其他']
const list = ref([])
const loading = ref(false)
const page = ref(1)
const pageSize = 10
const total = ref(0)
const keyword = ref('')
const category = ref('')
const dialog = ref(false)
const saving = ref(false)
// el-upload 自己的请求不走 axios，认证头要手动给；这里取的是 setup 时刻的 token 快照
// （token 变了要重新挂载本组件才会刷新，实际使用中登录态不会在页面内变，可接受）
const uploadHeaders = accessHeader()

// 编辑表单：fileUrl 为空 = 这本书只有外链，没有站内文件
const form = reactive({
    id: null,
    title: '',
    author: '',
    category: '专业',
    cover: '',
    description: '',
    url: '',
    fileUrl: '',
    fileSize: null,
    fileType: ''
})

/** 表单初值工厂（与上面的 form 结构必须一致，新增时靠它重置） */
function emptyForm() {
    return {
        id: null,
        title: '',
        author: '',
        category: '专业',
        cover: '',
        description: '',
        url: '',
        fileUrl: '',
        fileSize: null,
        fileType: ''
    }
}

/** 分页查询书目：keyword 匹配书名/作者，空条件不拼进参数 */
function load(target = 1) {
    loading.value = true
    page.value = target
    const params = {page: String(target), size: String(pageSize)}
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    if (category.value) params.category = category.value
    apiAdminCampusLibrary(params, data => {
        list.value = data.items || []
        total.value = Number(data.total || 0)
        loading.value = false
    }, message => {
        loading.value = false
        ElMessage.warning(message)
    })
}

/** 打开「添加资源」：清空表单（id=null 表示新增） */
function openAdd() {
    Object.assign(form, emptyForm())
    dialog.value = true
}

/**
 * 打开「编辑资源」：逐字段回填并把 null 归一成 ''（el-input 收到 null 会显示成字符串 "null"）。
 * 列表接口已经带上了 fileUrl/fileSize/fileType，所以不用再单独请求详情。
 */
function openEdit(row) {
    Object.assign(form, {
        id: row.id,
        title: row.title,
        author: row.author || '',
        category: row.category || '其他',
        cover: row.cover || '',
        description: row.description || '',
        url: row.url || '',
        fileUrl: row.fileUrl || '',
        fileSize: row.fileSize || null,
        fileType: row.fileType || ''
    })
    dialog.value = true
}

/** 保存书目：只校验书名；url / fileUrl 的合法性（http/https、文件是否存在）由后端把关 */
function save() {
    if (!form.title.trim()) {
        ElMessage.warning('请填写书名/资源名')
        return
    }
    saving.value = true
    apiAdminCampusLibrarySave({...form, id: form.id || null}, () => {
        saving.value = false
        dialog.value = false
        ElMessage.success(form.id ? '资源已更新' : '资源已添加')
        load(page.value)
    }, message => {
        saving.value = false
        ElMessage.warning(message)
    })
}

/**
 * 删除书目：后端会同时删掉 MinIO 里的电子书对象和所有人的阅读进度
 * （db_library_progress 按 rid 清理），所以不可恢复，务必确认。
 */
function remove(id) {
    ElMessageBox.confirm('确定删除这条资源吗？', '删除资源', {
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        type: 'warning'
    }).then(() => {
        apiAdminCampusLibraryDelete(id, () => {
            ElMessage.success('已删除')
            if (list.value.length === 1 && page.value > 1) page.value--
            load(page.value)
        }, message => ElMessage.warning(message))
    }).catch(() => {})
}

/**
 * 后端返回的图片路径是 MinIO 相对路径（/cache/... 或 /avatar/...），不是完整 URL。
 * 已经带 /images 前缀的直接拼 baseURL，否则补 /images —— 与 utils/quillSetup.js 里的拼法一致，
 * 漏掉这一步图片会按 5173 去解析成 404。
 */
function imageUrl(path) {
    if (!path) return ''
    if (/^https?:\/\//i.test(path)) return path
    const base = axios.defaults.baseURL || ''
    return path.startsWith('/images/') ? base + path : base + '/images' + path
}

/** 封面上传前校验：5MB 上限（硬编码在 ImageController 里，见坑 8） */
function beforeCover(file) {
    if (file.size > 5 * 1024 * 1024) {
        ElMessage.warning('封面不能超过 5MB')
        return false
    }
    return true
}

/**
 * 封面上传回调：这里拿到的是后端 RestBean 原文（el-upload 直传，不走 axios 拦截器），
 * 所以要自己判 code === 200 和弹提示。
 */
function handleCover(response) {
    if (response && response.code === 200 && response.data) {
        form.cover = response.data
        ElMessage.success('封面上传成功')
    } else {
        ElMessage.warning(response?.message || '封面上传失败')
    }
}

/** 字节数 → 可读大小；不到 1MB 时按 KB 显示（最小 1 KB，避免小文件显示 0 KB） */
function formatSize(bytes) {
    if (!bytes) return ''
    const mb = bytes / 1024 / 1024
    return mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`
}

/**
 * 电子书上传前校验：≤50MB、扩展名 .pdf / .epub。
 * 这里只挡明显的错误（content 校验在后端：PDF 魔数、EPUB zip 结构与 XML 良构性）。
 */
function beforeBookFile(file) {
    if (file.size > 50 * 1024 * 1024) {
        ElMessage.warning('电子书不能超过 50MB')
        return false
    }
    const name = (file.name || '').toLowerCase()
    const ok = name.endsWith('.pdf') || name.endsWith('.epub')
    if (!ok) {
        ElMessage.warning('只支持 PDF 或 EPUB 文件')
        return false
    }
    return true
}

/**
 * 电子书上传回调：后端返回 {path, size, type}，type ∈ pdf|epub。
 * 三个字段一起写进表单，保存资源时一并提交；此时只是「上传到 MinIO」，
 * 不点保存的话库里没有这条书，但 MinIO 上已经有文件了（坑 29）。
 */
function handleBookFile(response) {
    if (response && response.code === 200 && response.data) {
        form.fileUrl = response.data.path
        form.fileSize = response.data.size
        form.fileType = response.data.type
        ElMessage.success(`${response.data.type === 'epub' ? 'EPUB' : 'PDF'} 上传成功，保存后即可在线阅读`)
    } else {
        ElMessage.warning(response?.message || '电子书上传失败')
    }
}

onMounted(() => load(1))
</script>

<template>
    <div>
        <div class="toolbar">
            <el-input v-model="keyword" placeholder="搜索书名/作者..." clearable style="width: 220px"
                      @keyup.enter="load(1)" @clear="load(1)"/>
            <el-select v-model="category" placeholder="全部分类" clearable style="width: 140px" @change="load(1)">
                <el-option v-for="item in categories" :key="item" :label="item" :value="item"/>
            </el-select>
            <el-button @click="load(1)">查询</el-button>
            <el-button type="primary" :icon="Plus" @click="openAdd">添加资源</el-button>
        </div>

        <el-table :data="list" v-loading="loading" border stripe>
            <el-table-column label="封面" width="90">
                <template #default="{row}">
                    <!-- 没封面时用书名首字当占位块，比空白格子好看 -->
                    <img v-if="row.cover" :src="imageUrl(row.cover)" alt="" class="cover-thumb"/>
                    <div v-else class="cover-empty">{{ row.title?.charAt(0) }}</div>
                </template>
            </el-table-column>
            <el-table-column prop="title" label="书名/资源" min-width="200" show-overflow-tooltip/>
            <el-table-column prop="author" label="作者" width="140"/>
            <el-table-column prop="category" label="分类" width="90"/>
            <el-table-column label="站内阅读" width="100" align="center">
                <template #default="{row}">
                    <!-- 有 fileUrl 才能站内阅读，标签显示实际格式；没有就画个破折号 -->
                    <el-tag v-if="row.fileUrl" size="small" type="success" effect="plain">
                        {{ (row.fileType || 'pdf').toUpperCase() }}
                    </el-tag>
                    <span v-else class="no-file">—</span>
                </template>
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

        <el-dialog v-model="dialog" :title="form.id ? '编辑资源' : '添加资源'" width="640px"
                   :close-on-click-modal="false" destroy-on-close>
            <el-form label-width="80px">
                <el-form-item label="书名" required>
                    <el-input v-model="form.title" maxlength="120"/>
                </el-form-item>
                <el-form-item label="作者">
                    <el-input v-model="form.author" maxlength="80"/>
                </el-form-item>
                <el-form-item label="分类" required>
                    <el-select v-model="form.category" style="width: 180px">
                        <el-option v-for="item in categories" :key="item" :label="item" :value="item"/>
                    </el-select>
                </el-form-item>
                <el-form-item label="封面">
                    <div class="cover-upload">
                        <img v-if="form.cover" :src="imageUrl(form.cover)" alt="" class="cover-preview"/>
                        <!-- 直传 /api/image/cache（5MB 上限），认证头手动带，见 uploadHeaders -->
                        <el-upload :action="axios.defaults.baseURL + '/api/image/cache'"
                                   :headers="uploadHeaders" name="file" :show-file-list="false"
                                   accept="image/png,image/jpeg,image/webp"
                                   :before-upload="beforeCover" :on-success="handleCover">
                            <el-button :icon="UploadFilled">{{ form.cover ? '重新上传' : '上传封面' }}</el-button>
                        </el-upload>
                        <el-button v-if="form.cover" link type="danger" @click="form.cover = ''">移除</el-button>
                    </div>
                </el-form-item>
                <el-form-item label="简介">
                    <el-input v-model="form.description" type="textarea" :rows="4" maxlength="2000"
                              show-word-limit/>
                </el-form-item>
                <el-form-item label="阅读链接">
                    <!-- 外部链接：必须 http/https，后端会校验；和下面的站内文件可以同时存在 -->
                    <el-input v-model="form.url" maxlength="500" placeholder="https://..."/>
                </el-form-item>
                <el-form-item label="阅读文件">
                    <div class="pdf-upload">
                        <div v-if="form.fileUrl" class="pdf-current">
                            <el-tag size="small" type="success" effect="plain">
                                已上传 {{ (form.fileType || 'pdf').toUpperCase() }}
                            </el-tag>
                            <span class="pdf-size">{{ formatSize(form.fileSize) }}</span>
                            <el-button link type="danger"
                                       @click="form.fileUrl = ''; form.fileSize = null; form.fileType = ''">
                                移除
                            </el-button>
                        </div>
                        <!-- 上传到专门的电子书端点（50MB，校验真实文件格式），不是 /api/image/cache -->
                        <el-upload :action="axios.defaults.baseURL + '/api/admin/campus/library/file'"
                                   :headers="uploadHeaders" name="file" :show-file-list="false"
                                   accept=".pdf,.epub,application/pdf,application/epub+zip"
                                   :before-upload="beforeBookFile" :on-success="handleBookFile">
                            <el-button :icon="UploadFilled">
                                {{ form.fileUrl ? '重新上传电子书' : '上传 PDF / EPUB（≤50MB）' }}
                            </el-button>
                        </el-upload>
                        <!-- 「移除」只清表单里的三个字段，保存时才真正解绑（MinIO 上的旧对象不删） -->
                        <div class="pdf-hint">站内阅读支持 PDF 和 EPUB；只放公版或有授权的电子书</div>
                    </div>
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

.cover-thumb {
    width: 46px;
    height: 60px;
    object-fit: cover;
    border-radius: 4px;
    display: block;
}

.cover-empty {
    width: 46px;
    height: 60px;
    border-radius: 4px;
    display: flex;
    align-items: center;
    justify-content: center;
    color: #fff;
    font-weight: 700;
    background: linear-gradient(135deg, #409eff, #9b59b6);
}

.cover-upload {
    display: flex;
    align-items: center;
    gap: 10px;
}

.cover-preview {
    width: 60px;
    height: 80px;
    object-fit: cover;
    border-radius: 4px;
}

.no-file {
    color: var(--el-text-color-placeholder);
}

.pdf-upload {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
}

.pdf-current {
    display: flex;
    align-items: center;
    gap: 8px;
}

.pdf-size {
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

.pdf-hint {
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

.pager {
    display: flex;
    justify-content: flex-end;
    margin-top: 14px;
}
</style>
