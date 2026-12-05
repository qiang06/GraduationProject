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
// 书目增删查统一走 @/net/api（管理端接口，需 ROLE_admin），页面里不拼 /api/admin 裸串
import {
    apiAdminCampusLibrary,
    apiAdminCampusLibraryDelete,
    apiAdminCampusLibrarySave
} from '@/net/api'

// 书目分类：字符串枚举，与 db_library_resource.category 存的值一致
const categories = ['专业', '文学', '考试', '其他']
// 当前页数据：元素就是列表接口返回的行对象，编辑时靠 row.id 定位，本地不维护第二份副本
const list = ref([])
// 表格 loading：查询/翻页期间为 true，防止用户连点分页按钮打出并发请求
const loading = ref(false)
// 当前页码，与 el-pagination 的 current-page 双向绑定；删最后一条时会回退一页
const page = ref(1)
// 每页条数固定 10（论坛列表允许用户改，这里不给选择器，减少一个状态）
const pageSize = 10
// 总记录数，只给分页器显示「共 N 条」用，前端不拿它做裁剪
const total = ref(0)
// 搜索关键词：匹配书名或作者；只存原始输入，trim 在发请求时做，保留用户输入的空格
const keyword = ref('')
// 分类筛选：空串代表「全部分类」，非空才作为查询参数下传
const category = ref('')
// 新增/编辑弹窗开关，标题由 form.id 是否为空决定，所以打开前必须先填/清 form
const dialog = ref(false)
// 保存请求进行中标记，绑到「保存」按钮的 loading，防止双击提交出两条资源
const saving = ref(false)
// el-upload 自己的请求不走 axios，认证头要手动给；这里取的是 setup 时刻的 token 快照
// （token 变了要重新挂载本组件才会刷新，实际使用中登录态不会在页面内变，可接受）
const uploadHeaders = accessHeader()

// 编辑表单：fileUrl 为空 = 这本书只有外链，没有站内文件
const form = reactive({
    id: null, // 资源主键；null = 新增（保存时后端走 insert），有值 = 编辑
    title: '', // 书名/资源名，唯一必填项，入库前 trim（后端 @NotBlank 也会拦）
    author: '', // 作者，可空；展示时不做「未知」填充，保持空白
    category: '专业', // 分类，默认「专业」，必须是 categories 里的某一项
    // 下面这几个是「展示类」字段：列表卡片、详情页头部只读它们，不参与阅读路径判断
    cover: '', // 封面在 MinIO 的相对路径（/cache/...），由封面上传回调写入
    description: '', // 简介，纯文本，最多 2000 字（模板 maxlength 与后端一致）
    // 下面是「阅读类」字段：url 是外部链接，fileUrl/fileSize/fileType 是站内文件，共同决定怎么读
    url: '', // 外部阅读链接，必须 http/https，合法性由后端校验
    fileUrl: '', // 站内阅读文件的 MinIO 路径；空串表示这本书没有站内文件
    fileSize: null, // 文件字节数，仅用于详情页/表单显示可读大小，null 表示无文件
    fileType: '' // 文件类型，只有 pdf / epub 两种，决定读者组件用哪套渲染
})

/** 表单初值工厂（与上面的 form 结构必须一致，新增时靠它重置） */
function emptyForm() {
    // 注意：这里每一行的值都必须与 form 的初值保持同步，否则「添加」后再「编辑」会看到脏字段
    return {
        id: null, // 新增没有主键，后端据此判断走 insert
        title: '', // 书名留空，由用户填
        author: '', // 作者留空
        category: '专业', // 与 form 同一个默认分类，避免下拉框显示空
        // 以上是展示字段，顺序与 form 完全对应：改结构时两处一起改，否则「添加」后会残留脏字段
        cover: '', // 没有封面，模板会退化成首字占位块
        description: '', // 简介留空
        url: '', // 没有外链
        // 站内文件三件套必须一起清：只清 fileUrl 会留下「无文件却有格式标签」的脏状态
        fileUrl: '', // 没有站内文件，保存后这本书只能靠外链读
        fileSize: null, // 用 null 而不是 0，formatSize(0) 会返回空串
        fileType: '' // 与 fileUrl 同步清空，避免残留上一本的 epub/pdf 标签
    }
}

/** 分页查询书目：keyword 匹配书名/作者，空条件不拼进参数 */
function load(target = 1) {
    // 先置 loading：翻页按钮在请求返回前不会给出任何反馈，只能靠表格遮罩提示
    loading.value = true
    // 页码立刻回写，保证分页器高亮与本次请求一致；失败时也停在这页，用户可原地重试
    page.value = target
    // page/size 转字符串再传：后端按 String 接收后自行解析，也避免数字被序列化成科学计数
    const params = {page: String(target), size: String(pageSize)}
    // 关键词去空白后为空就不传（等价于不过滤）；不传比传空串少一次后端判空
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    // 分类同理：空串是「全部分类」，不拼参数，让后端走不加 where 的分支
    if (category.value) params.category = category.value
    // 回调式调用：成功进第一个箭头函数，失败（含 401/403）进第二个；请求本身在 net/api 里带 token
    apiAdminCampusLibrary(params, data => {
        // 后端空结果可能给 data:null，兜成空数组，模板 v-for 不会因此报错
        list.value = data.items || []
        // total 可能是数字或字符串，Number 归一后给分页器，避免 "0" 这类字符串被当假值
        total.value = Number(data.total || 0)
        // 成功也要复位，否则表格会一直转圈
        loading.value = false
    }, message => {
        // 失败复位 loading，但不清空 list：用户还能看着上一次的结果继续操作
        loading.value = false
        // 这里的 message 来自 RestBean.message（如无权限、参数非法），直接提示即可
        ElMessage.warning(message)
    })
}

/** 打开「添加资源」：清空表单（id=null 表示新增） */
function openAdd() {
    // 用工厂重建初值而不是逐个写 ''：以后加字段只改 emptyForm，这里不会漏
    Object.assign(form, emptyForm())
    // 打开弹窗；此时 id 为 null，弹窗标题与保存成功提示都会走「添加」分支
    dialog.value = true
}

/**
 * 打开「编辑资源」：逐字段回填并把 null 归一成 ''（el-input 收到 null 会显示成字符串 "null"）。
 * 列表接口已经带上了 fileUrl/fileSize/fileType，所以不用再单独请求详情。
 */
function openEdit(row) {
    // 逐字段赋值（不用 Object.assign(form, row)）：row 可能少字段或带 null，需要逐个归一
    Object.assign(form, {
        id: row.id, // 主键必须有，保存时据此走 update，缺失会被后端当成新增
        title: row.title, // 书名不做兜底，为空说明数据本身异常，交给保存校验去提示
        author: row.author || '', // 作者可空，null 归一成空串，否则输入框里会出现 null 字样
        category: row.category || '其他', // 老数据没分类时落到「其他」，避免下拉框显示空白
        cover: row.cover || '', // 无封面归一成空串，模板的 v-if 才能正确判断
        // 下面是「阅读路径」字段：url 与 fileUrl 互不影响，可能只有其中一个（见文件头两条读取路径）
        description: row.description || '', // 简介可能为 null（早期数据），归一后 textarea 才正常
        url: row.url || '', // 无外链归一成空串
        fileUrl: row.fileUrl || '', // 无站内文件归一成空串，决定「已上传」区块是否出现
        fileSize: row.fileSize || null, // 保持 null 而不是 0：formatSize 对 0 和 null 都返回空
        fileType: row.fileType || '' // 无文件时清空类型，避免残留上一本书的格式标签
    })
    // 先回填再开弹窗，防止弹窗先渲染出上一轮的旧值闪一下
    dialog.value = true
}

/** 保存书目：只校验书名；url / fileUrl 的合法性（http/https、文件是否存在）由后端把关 */
function save() {
    // 书名是唯一必填（库里 title NOT NULL），空白直接拦下，省一次无效往返
    if (!form.title.trim()) {
        // 用 toast 而不是 el-form rules：本页表单没配 rules，这里是最省事的兜底
        ElMessage.warning('请填写书名/资源名')
        // 提前返回，不把空标题发给后端（后端会 400，但没必要多一次请求）
        return
    }
    // 置 saving 让按钮转圈并禁用，双击不会提交两次（那会插出两条重复资源）
    saving.value = true
    // 展开 reactive 表单做浅拷贝提交；id 为 0/'' 时统一成 null，后端据此判断新增还是更新
    apiAdminCampusLibrarySave({...form, id: form.id || null}, () => {
        // 先复位保存态再关弹窗，避免关闭动画期间按钮还在转圈
        saving.value = false
        // 关闭弹窗；destroy-on-close 会销毁表单项，下次打开是全新实例
        dialog.value = false
        // 按 id 区分文案：有 id 说明这次是编辑，否则是新增
        ElMessage.success(form.id ? '资源已更新' : '资源已添加')
        // 重拉当前页：新增要看到新行，编辑要看到改后的值，原地刷新比分页跳回 1 更符合预期
        load(page.value)
    }, message => {
        // 后端把 url 非 http/https、文件不存在等校验结果放这里，原样弹给用户
        saving.value = false
        ElMessage.warning(message)
    })
}

/**
 * 删除书目：后端会同时删掉 MinIO 里的电子书对象和所有人的阅读进度
 * （db_library_progress 按 rid 清理），所以不可恢复，务必确认。
 */
function remove(id) {
    // 先弹二次确认：删除会连带清文件与阅读进度，没有回收站
    ElMessageBox.confirm('确定删除这条资源吗？', '删除资源', {
        confirmButtonText: '删除', // 确认按钮文案写「删除」而不是「确定」，让人再看一眼后果
        cancelButtonText: '取消', // 取消按钮显式给文案，避免默认的 OK/Cancel 混语言
        type: 'warning' // 黄色警告图标，区别于普通提示
    }).then(() => {
        // 用户点了确认才发请求；id 直接用 row.id，不依赖 form 里可能没回填的值
        apiAdminCampusLibraryDelete(id, () => {
            ElMessage.success('已删除')
            // 删的是本页最后一条且不在第一页：先回退一页，否则会停在一个空页
            if (list.value.length === 1 && page.value > 1) page.value--
            // 重新拉当前页，让 total 与列表同步
            load(page.value)
        }, message => ElMessage.warning(message))
        // 点「取消」或按 ESC/点遮罩都会走 reject，这里显式吞掉，避免未处理的 Promise 警告
    }).catch(() => {})
}

/**
 * 后端返回的图片路径是 MinIO 相对路径（/cache/... 或 /avatar/...），不是完整 URL。
 * 已经带 /images 前缀的直接拼 baseURL，否则补 /images —— 与 utils/quillSetup.js 里的拼法一致，
 * 漏掉这一步图片会按 5173 去解析成 404。
 */
function imageUrl(path) {
    // 空值返回空串：src="" 会让浏览器把当前页面地址当图片再请求一次，并显示破图
    if (!path) return ''
    // 历史数据里可能有直连外链的封面，已是完整 URL 就原样用，不重复拼前缀
    if (/^https?:\/\//i.test(path)) return path
    // baseURL 由 main.js 从 VITE_API_BASE_URL 注入，开发态一般是 http://localhost:8080
    const base = axios.defaults.baseURL || ''
    // 已带 /images 前缀的不再重复补；其余 MinIO 相对路径统一挂到 /images 下
    return path.startsWith('/images/') ? base + path : base + '/images' + path
}

/** 封面上传前校验：5MB 上限（硬编码在 ImageController 里，见坑 8） */
function beforeCover(file) {
    // 5MB 与后端 ImageController 的硬编码保持一致；前端先挡只为省流量，不是安全边界
    if (file.size > 5 * 1024 * 1024) {
        // 返回 false 会阻止 el-upload 发请求，文件不会进入上传列表
        ElMessage.warning('封面不能超过 5MB')
        return false
    }
    // 返回 true 才放行；这里返回布尔值而不是 Promise，所以是同步校验
    return true
}

/**
 * 封面上传回调：这里拿到的是后端 RestBean 原文（el-upload 直传，不走 axios 拦截器），
 * 所以要自己判 code === 200 和弹提示。
 */
function handleCover(response) {
    // 直传结果没有统一拦截器，必须自己判 code 与 data 是否存在
    if (response && response.code === 200 && response.data) {
        // data 是 MinIO 相对路径（/cache/yyyyMMdd/uuid），原样入表单，保存时入库
        form.cover = response.data
        ElMessage.success('封面上传成功')
    } else {
        // response 可能为空（网络错误），故用可选链；再兜一句通用文案
        ElMessage.warning(response?.message || '封面上传失败')
    }
}

/** 字节数 → 可读大小；不到 1MB 时按 KB 显示（最小 1 KB，避免小文件显示 0 KB） */
function formatSize(bytes) {
    // 0 与 null 都返回空串：模板里靠这个空串决定要不要渲染大小文本
    if (!bytes) return ''
    // 先统一换算成 MB，再决定用 MB 还是 KB 展示，避免两套换算分支重复
    const mb = bytes / 1024 / 1024
    // ≥1MB 保留 1 位小数；更小的按 KB 四舍五入，Math.max(1, ...) 防止小文件显示成 0 KB
    return mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`
}

/**
 * 电子书上传前校验：≤50MB、扩展名 .pdf / .epub。
 * 这里只挡明显的错误（content 校验在后端：PDF 魔数、EPUB zip 结构与 XML 良构性）。
 */
function beforeBookFile(file) {
    // 50MB 与 spring.servlet.multipart.max-file-size 对齐；超限后端会直接拒绝，前端先拦体验更好
    if (file.size > 50 * 1024 * 1024) {
        ElMessage.warning('电子书不能超过 50MB')
        return false
    }
    // 只按扩展名粗筛（真正的魔数/结构校验在后端），所以不能作为「文件一定合法」的依据
    const name = (file.name || '').toLowerCase()
    // toLowerCase 归一大小写，避免 .PDF / .Epub 被误判成不支持
    const ok = name.endsWith('.pdf') || name.endsWith('.epub')
    if (!ok) {
        ElMessage.warning('只支持 PDF 或 EPUB 文件')
        return false
    }
    // 通过同步校验，放行上传
    return true
}

/**
 * 电子书上传回调：后端返回 {path, size, type}，type ∈ pdf|epub。
 * 三个字段一起写进表单，保存资源时一并提交；此时只是「上传到 MinIO」，
 * 不点保存的话库里没有这条书，但 MinIO 上已经有文件了（坑 29）。
 */
function handleBookFile(response) {
    // 同样是 RestBean 原文，必须自己判 code 与 data
    if (response && response.code === 200 && response.data) {
        // path 是 MinIO 对象路径，阅读时由 /api/campus/library/{id}/file 转成登录态受控的文件流
        form.fileUrl = response.data.path
        // size 用于表单/详情页显示可读大小，后端也会据此判断文件是否缺失
        form.fileSize = response.data.size
        // type 只有 pdf / epub，决定读者组件走 PDF.js 还是 epub.js
        form.fileType = response.data.type
        // 提示里带上真实格式：用户传了 EPUB 却以为能按 PDF 处理时能立刻发现
        ElMessage.success(`${response.data.type === 'epub' ? 'EPUB' : 'PDF'} 上传成功，保存后即可在线阅读`)
    } else {
        // 坏 EPUB（XML 不良构）、伪造 PDF 都会带具体 message，例如「xxx.xhtml 第 20 行」
        ElMessage.warning(response?.message || '电子书上传失败')
    }
}

// 首次挂载拉第一页；load 的默认参数就是 1，这里显式写出来是为了读代码时不猜
onMounted(() => load(1))
</script>

<template>
    <div>
        <!-- 顶部工具栏：搜索、分类筛选、查询、新增；筛选变更都立刻查第 1 页，不额外点按钮 -->
        <div class="toolbar">
            <!-- 关键词输入：回车与清空都直接查询，省掉一次点「查询」的操作 -->
            <el-input v-model="keyword" placeholder="搜索书名/作者..." clearable style="width: 220px"
                      @keyup.enter="load(1)" @clear="load(1)"/>
            <!-- 分类下拉：@change 立即查询；clearable 清空后 category 变空串 = 全部分类 -->
            <el-select v-model="category" placeholder="全部分类" clearable style="width: 140px" @change="load(1)">
                <el-option v-for="item in categories" :key="item" :label="item" :value="item"/>
            </el-select>
            <!-- 手动查询按钮：给不习惯回车的人留的入口，行为与回车一致（回到第 1 页） -->
            <el-button @click="load(1)">查询</el-button>
            <!-- 新增入口：先重置表单再开弹窗，所以反复点也不会带上上一次的残留 -->
            <el-button type="primary" :icon="Plus" @click="openAdd">添加资源</el-button>
        </div>

        <!-- 书目表格：v-loading 绑 loading，翻页期间盖一层遮罩防止重复点击 -->
        <el-table :data="list" v-loading="loading" border stripe>
            <!-- 封面列给固定宽度，缩略图尺寸固定，行高才不会被不同比例的封面撑歪 -->
            <el-table-column label="封面" width="90">
                <template #default="{row}">
                    <!-- 没封面时用书名首字当占位块，比空白格子好看 -->
                    <img v-if="row.cover" :src="imageUrl(row.cover)" alt="" class="cover-thumb"/>
                    <div v-else class="cover-empty">{{ row.title?.charAt(0) }}</div>
                </template>
            </el-table-column>
            <!-- 书名列用 min-width + tooltip：长书名只截断显示，悬停看全文，避免横向滚动 -->
            <el-table-column prop="title" label="书名/资源" min-width="200" show-overflow-tooltip/>
            <!-- 作者可空，prop 直接取字段，空值就显示空白（不做「佚名」之类的填充） -->
            <el-table-column prop="author" label="作者" width="140"/>
            <!-- 分类列直接展示库里的中文字符串，与筛选下拉的取值同源，不用再映射 -->
            <el-table-column prop="category" label="分类" width="90"/>
            <!-- 站内阅读列：只表达「有没有文件、是什么格式」，不给入口（用户端才有阅读按钮） -->
            <el-table-column label="站内阅读" width="100" align="center">
                <template #default="{row}">
                    <!-- 有 fileUrl 才能站内阅读，标签显示实际格式；没有就画个破折号 -->
                    <el-tag v-if="row.fileUrl" size="small" type="success" effect="plain">
                        {{ (row.fileType || 'pdf').toUpperCase() }}
                    </el-tag>
                    <span v-else class="no-file">—</span>
                </template>
            </el-table-column>
            <!-- 操作列固定在右侧：表格列多时横向滚动也不会把按钮推出视野 -->
            <el-table-column label="操作" width="150" fixed="right">
                <template #default="{row}">
                    <!-- 编辑：整行数据直接传给 openEdit，列表接口已带文件字段，不用再查详情 -->
                    <el-button link type="primary" :icon="Edit" @click="openEdit(row)">编辑</el-button>
                    <!-- 删除：只传 id，避免把整行数据放进闭包（后续刷新会导致引用过期） -->
                    <el-button link type="danger" :icon="Delete" @click="remove(row.id)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <!-- 分页器靠右：layout 去掉 size/jumper，因为每页条数是固定的，不做用户可选 -->
        <div class="pager">
            <el-pagination v-model:current-page="page" :page-size="pageSize" :total="total"
                           layout="total, prev, pager, next" background @current-change="load"/>
        </div>

        <!-- 新增/编辑共用同一个弹窗：标题与提交行为全看 form.id，所以打开前必须先重置/回填 -->
        <el-dialog v-model="dialog" :title="form.id ? '编辑资源' : '添加资源'" width="640px"
                   :close-on-click-modal="false" destroy-on-close>
            <el-form label-width="80px">
                <!-- 书名：唯一必填项，maxlength 与后端字段长度一致 -->
                <el-form-item label="书名" required>
                    <el-input v-model="form.title" maxlength="120"/>
                </el-form-item>
                <!-- 作者：可空，留空时列表列显示空白 -->
                <el-form-item label="作者">
                    <el-input v-model="form.author" maxlength="80"/>
                </el-form-item>
                <!-- 分类：选项与筛选栏共用 categories，保证两处永远一致 -->
                <el-form-item label="分类" required>
                    <el-select v-model="form.category" style="width: 180px">
                        <el-option v-for="item in categories" :key="item" :label="item" :value="item"/>
                    </el-select>
                </el-form-item>
                <!-- 封面：预览图 + 直传按钮 + 移除，三者横排；cover 为空时不显示预览与移除 -->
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
                        <!-- 只清 form.cover：MinIO 上的旧图不删，保存后这条记录才真正不再引用它 -->
                        <el-button v-if="form.cover" link type="danger" @click="form.cover = ''">移除</el-button>
                    </div>
                </el-form-item>
                <!-- 简介：多行文本，show-word-limit 给出字数提示，上限与后端 2000 一致 -->
                <el-form-item label="简介">
                    <el-input v-model="form.description" type="textarea" :rows="4" maxlength="2000"
                              show-word-limit/>
                </el-form-item>
                <!-- 外链与站内文件可以同时存在：用户端两个入口都显示，读哪个由用户决定 -->
                <el-form-item label="阅读链接">
                    <!-- 外部链接：必须 http/https，后端会校验；和下面的站内文件可以同时存在 -->
                    <el-input v-model="form.url" maxlength="500" placeholder="https://..."/>
                </el-form-item>
                <!-- 站内阅读文件：显示当前状态、上传入口与版权提示，纵向排列 -->
                <el-form-item label="阅读文件">
                    <div class="pdf-upload">
                        <!-- 已上传状态行：格式标签 + 可读大小 + 移除 -->
                        <div v-if="form.fileUrl" class="pdf-current">
                            <el-tag size="small" type="success" effect="plain">
                                已上传 {{ (form.fileType || 'pdf').toUpperCase() }}
                            </el-tag>
                            <span class="pdf-size">{{ formatSize(form.fileSize) }}</span>
                            <!-- 「移除」三个字段一起清，否则会留下「无文件但有格式标签」的脏状态 -->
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
                            <!-- 按钮文案随是否已有文件切换：「重新上传」意味着旧对象会被新 path 覆盖引用 -->
                            <el-button :icon="UploadFilled">
                                {{ form.fileUrl ? '重新上传电子书' : '上传 PDF / EPUB（≤50MB）' }}
                            </el-button>
                        </el-upload>
                        <!-- 「移除」只清表单里的三个字段，保存时才真正解绑（MinIO 上的旧对象不删） -->
                        <div class="pdf-hint">站内阅读支持 PDF 和 EPUB；只放公版或有授权的电子书</div>
                    </div>
                </el-form-item>
            </el-form>
            <!-- 底部操作：取消只关弹窗不提交，保存带 loading 防重复提交 -->
            <template #footer>
                <!-- 取消直接关弹窗：不校验、不提交，表单里的改动就丢了（下次打开会重新回填/重置） -->
                <el-button @click="dialog = false">取消</el-button>
                <el-button type="primary" :loading="saving" @click="save">保存</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<!-- 模板到此结束：以下样式全部带 scoped，不会渗到 AdminView 的侧栏与内容区 -->
<style scoped>
/* 工具栏：flex + wrap，管理端内容区在 1280 宽下只剩一千出头，窄屏时按钮换行而不是横向溢出 */
.toolbar {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
    margin-bottom: 12px;
}

/* 列表缩略图固定 46×60：object-fit 用 cover 裁切，不同比例的封面不会把行高撑歪 */
.cover-thumb {
    width: 46px;
    height: 60px;
    /* object-fit: cover 裁掉多余部分保证不变形；display: block 去掉行内图底部的基线空隙 */
    object-fit: cover;
    border-radius: 4px;
    display: block;
}

/* 无封面占位：与缩略图同尺寸同圆角，渐变底 + 白色书名首字，视觉上仍占位不塌陷 */
.cover-empty {
    width: 46px;
    height: 60px;
    border-radius: 4px;
    display: flex;
    /* 用 flex 居中而不是 line-height：占位字可能是汉字/字母混排，行高法常常偏上偏下 */
    align-items: center;
    justify-content: center;
    color: #fff;
    font-weight: 700;
    background: linear-gradient(135deg, #409eff, #9b59b6);
}

/* 封面上传区横排：预览图、上传按钮、移除按钮同一行，垂直居中 */
.cover-upload {
    display: flex;
    align-items: center;
    gap: 10px;
}

/* 表单内封面预览 60×80：比列表略大，便于确认是不是传错图；cover 裁切保持比例 */
.cover-preview {
    width: 60px;
    height: 80px;
    object-fit: cover;
    border-radius: 4px;
}

/* 破折号占位用占位符文字色：与右侧 el-tag 并列时不抢视觉重点 */
.no-file {
    color: var(--el-text-color-placeholder);
}

/* 阅读文件区纵向排列：状态行、上传按钮、提示文字各占一行，左对齐避免按钮被拉满宽 */
.pdf-upload {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
}

/* 「已上传」状态行横排：格式标签、文件大小、移除按钮，间距 8px 不贴在一起 */
.pdf-current {
    display: flex;
    align-items: center;
    gap: 8px;
}

/* 文件大小用 13px 次要色，弱化在绿色标签之后，主次分明 */
.pdf-size {
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 版权提示用 12px 次要色，是提醒不是警告，不占用醒目的错误色 */
.pdf-hint {
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 分页器靠右：与表格右侧「操作」列对齐，符合后台页面的阅读动线 */
.pager {
    display: flex;
    justify-content: flex-end;
    margin-top: 14px;
}
</style>
