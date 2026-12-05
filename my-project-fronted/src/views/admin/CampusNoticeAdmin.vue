<!--
  管理后台 → 校园服务 → 通知管理。
  数据库里是 db_notice，管理员在这里做完整的增删改查 + 置顶，用户在 /index/notices 只读。
  字段约定：category 是**字符串枚举**（教务/考试/选课/其他，DB 里直接存中文），
  和论坛分类（db_topic_type 有独立表 + id）不一样，所以这里的下拉是写死的常量数组。
  置顶接口参数是 {id, top}（注意论坛那边是 {tid, status}，两个模块命名不统一是历史遗留，别照抄）。
  正文富文本和论坛公告一样：入库过 ContentSanitizer，判空按纯文本（空标签不算内容）。
  内部结构：script 里 list/page/loading 是一套经典「服务端分页」状态，form 是一份新增/编辑复用的表单；
  template 是「工具条 + 表格 + 分页 + 弹窗表单」，弹窗开 destroy-on-close 让富文本每次重建。
  两个容易踩的点：① 列表接口不返回 content，编辑时必须单独取正文，不能 Object.assign 合并列表行；
  ② 置顶用单向绑定 + 接口成功后再回写 row.top，否则请求失败时开关会先跳走，界面与库不一致。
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
// 当前页的数据行；每项含 id/title/category/top/publisher/publishTime，但**不含 content**
const list = ref([])
// 表格 loading：由 load() 置真、成功回调与失败回调都置假，避免请求失败后表格一直转圈
const loading = ref(false)
// 当前页码，从 1 开始；删除当前页最后一条时会先退一格再请求，防止停在空页
const page = ref(1)
// 每页条数固定 10（普通 const，不参与响应式，因为界面上不允许改每页条数）
const pageSize = 10
// 总条数，由后端 total 字段回填，只供 el-pagination 算总页数
const total = ref(0)
// 标题搜索关键词；实际请求时用 trim 后的值，避免尾部空格导致后端 like 匹配不到
const keyword = ref('')
// 空串 = 不按分类过滤（el-select 的 clearable 会把它清成 ''）
const category = ref('')
// 弹窗显隐：同时承担「新增」与「编辑」两种模式，靠 form.id 是否为空来区分
const dialog = ref(false)
// 保存按钮的 loading，防止连点重复提交同一条通知
const saving = ref(false)

// 表单：top 用布尔方便 el-switch，提交给后端时后端按 0/1 存
const form = reactive({
    // 主键；null 表示新增（后端据此走 INSERT 而不是 UPDATE）
    id: null,
    // 标题，必填，后端 NoticeSaveVO 限 120 字，与模板里 maxlength 对齐
    title: '',
    // 分类，默认「教务」，只允许 categories 里的四个值
    category: '教务',
    // 正文 HTML 字符串，由 RichTextEditor 双向绑定；判空时要先剥标签
    content: '',
    // 是否置顶，后端存 0/1，这里用布尔给 el-switch
    top: false,
    // 发布人展示名（如「教务处」「学生处」），不是外键，纯文本字段
    publisher: '教务处'
})

// 补充：排序由后端负责（置顶优先 + 发布时间倒序），前端不做任何重排；
// 参数 target 是目标页码，默认第 1 页，翻页、搜索、删除后重新拉取都复用它。
/** 分页查询；只把非空条件拼进参数，空串会让后端按「等于空」处理 */
function load(target = 1) {
    // 先置 loading，让请求期间表格骨架遮罩出现，也让用户知道点击已生效
    loading.value = true
    // 立刻同步 page，后面 load(page.value) 与 el-pagination 的当前页才不会打架
    page.value = target
    // 分页参数统一转成字符串：axios 拼 query 时行为一致，后端 @RequestParam 也能直接接
    const params = {page: String(target), size: String(pageSize)}
    // 关键词为空串时不传该字段，否则后端会把 category/keyword 当成「等于 ''」的过滤条件
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    // 分类空串同理：clearable 清空后应该回到「全部」，而不是查分类为空的数据
    if (category.value) params.category = category.value
    // 三个回调式接口：成功、失败都由页面自己收尾，保证 loading 一定被复位
    apiAdminCampusNotices(params, data => {
        // 后端分页对象里 items 是当前页列表；兜底成空数组，模板 v-for 不会因 null 报错
        list.value = data.items || []
        // total 可能是数字或字符串，统一 Number 化，el-pagination 需要数值
        total.value = Number(data.total || 0)
        // 成功路径复位 loading
        loading.value = false
    }, message => {
        // 失败（如 token 过期、后端 500）也要关掉 loading，否则页面卡在加载态
        loading.value = false
        // 用 warning 而不是 success：把后端给的错误文案原样弹给管理员
        ElMessage.warning(message)
    })
}

/** 打开「发布通知」：整份表单重置为默认值（id=null 表示新增） */
function openAdd() {
    // 用 Object.assign 原地覆盖而不是重新赋值 reactive 对象，保持模板里的引用不变
    Object.assign(form, {
        // 新增态：主键清空，后端据此走 insert
        id: null,
        // 标题清空，避免上次编辑的标题被误提交成新通知
        title: '',
        // 分类回到默认「教务」
        category: '教务',
        // 正文清空（配合 destroy-on-close 让富文本也真的清掉）
        content: '',
        // 新增默认不置顶
        top: false,
        // 发布人回到默认值，管理员可以改
        publisher: '教务处'
    })
    // 最后再打开弹窗，避免弹窗先出现再看到表单被刷新的闪烁
    dialog.value = true
}

/**
 * 打开「编辑通知」。
 * 逐字段显式赋值而不是 Object.assign(form, row)：列表接口返回的行不含 content，
 * 直接合并会丢掉正文；同时把 top 从 0/1 转成布尔给 el-switch 用。
 */
function openEdit(row) {
    // 逐字段挑需要的值，多余的列（publishTime 等）不会被带进提交体
    Object.assign(form, {
        // 主键照抄，后端据此走 update
        id: row.id,
        // 标题回填；后端校验非空，这里不用兜底
        title: row.title,
        // 分类回填；若库里存了枚举外的旧值，下拉会显示原值但仍可改
        category: row.category,
        // 列表行里通常没有 content，缺失时给空串，避免 undefined 传给富文本组件
        content: row.content || '',
        // 严格等于 1 才视为置顶，避免字符串 '1' 或 null 被当成真
        top: row.top === 1,
        // 发布人缺失时回落默认值，防止输入框空白提交后把库里的发布人清掉
        publisher: row.publisher || '教务处'
    })
    // 表单就绪后再开弹窗
    dialog.value = true
}

/**
 * 保存（新增/更新同一个接口，靠 id 区分）。
 * 正文判空要去掉标签：Quill 的空文档是 `<p><br></p>`，不处理会被当成有内容提交。
 * 保存后留在当前页（page.value），避免编辑第 2 页的通知后被弹回第 1 页。
 */
function save() {
    // 标题只填空格等于没填，所以 trim 后判空
    if (!form.title.trim()) {
        // 早退：不发请求，直接提示，省一次后端校验往返
        ElMessage.warning('请填写通知标题')
        // 中断保存流程
        return
    }
    // 正文先剥掉所有标签再 trim：`<p><br></p>`、`<p>&nbsp;</p>` 这类都算空
    if (!form.content || !form.content.replace(/<[^>]+>/g, '').trim()) {
        // 与后端「公告内容不能为空」保持一致的提示语，管理员不会看到前后端两套说法
        ElMessage.warning('请填写通知正文')
        // 中断保存流程
        return
    }
    // 通过前端校验后才上锁，避免校验失败还留着 loading
    saving.value = true
    // 展开 form 再显式覆盖 id：id 为 0/'' 时也归一成 null，确保后端理解为「新增」
    apiAdminCampusNoticeSave({...form, id: form.id || null}, () => {
        // 成功后先解锁，再关弹窗，顺序反了会看到按钮还在转
        saving.value = false
        // 关闭弹窗（destroy-on-close 会顺手销毁富文本实例）
        dialog.value = false
        // 提示语按是否有 id 区分新增/更新，让管理员确认动作类型
        ElMessage.success(form.id ? '通知已更新' : '通知已发布')
        // 停在原页码重查：新增会落到第 1 页，但编辑第 2 页时不该跳页
        load(page.value)
    }, message => {
        // 失败解锁，让管理员能改完再点一次
        saving.value = false
        // 后端校验失败（如标题超长）的文案直接弹出来
        ElMessage.warning(message)
    })
}

/**
 * 置顶开关。
 * el-switch 用的是 :model-value 单向绑定（不是 v-model），所以必须等接口成功后再把
 * row.top 改成 1/0 —— 否则请求失败时开关会先跳过去，界面和库里不一致。
 *
 * @param row   表格行对象，直接改它的 top 会立即反映到界面上
 * @param value el-switch 抛出的新布尔值
 */
function toggleTop(row, value) {
    // 三个参数：id、布尔、成功回调；后端按 1/0 落库，前端只传布尔
    apiAdminCampusNoticeTop(row.id, value, () => {
        // 只有成功才回写，界面状态永远等于服务端状态
        row.top = value ? 1 : 0
        // 提示语跟着方向变化，便于确认点的是置顶还是取消
        ElMessage.success(value ? '已置顶' : '已取消置顶')
        // 失败时只提示，不动 row.top，开关会自动弹回原位
    }, message => ElMessage.warning(message))
}

/** 删除通知：删的是当前页最后一条时页码退一格，避免停在空页 */
function remove(id) {
    // 二次确认：删除不可撤销，且会连带清掉用户端的详情页
    ElMessageBox.confirm('确定删除这条通知吗？', '删除通知', {
        // 确认按钮文案改成「删除」而不是默认「确定」，降低误点概率
        confirmButtonText: '删除',
        // 取消按钮保持默认语义
        cancelButtonText: '取消',
        // warning 图标提醒这是破坏性操作
        type: 'warning'
    }).then(() => {
        // 用户确认后才真正发删除请求
        apiAdminCampusNoticeDelete(id, () => {
            // 先提示成功，再重查列表
            ElMessage.success('已删除')
            // 本页只有这一条且不是第 1 页时退一格，否则重查会拿到空列表
            if (list.value.length === 1 && page.value > 1) page.value--
            // 用（可能已退格的）页码重查
            load(page.value)
        }, message => ElMessage.warning(message))
        // 点「取消」或按 ESC 也会 reject，这里吞掉异常，避免控制台出现未处理 Promise
    }).catch(() => {})
}

/** 格式化成「YYYY-MM-DD HH:mm」，与用户端列表/详情保持一致 */
function formatTime(time) {
    // 后端可能返回 null（种子数据缺列），空值直接给空串，避免出现 Invalid Date
    if (!time) return ''
    // 交给 Date 解析：后端返回的是 ISO 或 'yyyy-MM-dd HH:mm:ss'，两种都能吃
    const d = new Date(time)
    // 补零工具：月和日要两位，9 月显示成 09
    const pad = n => String(n).padStart(2, '0')
    // getMonth() 从 0 开始，所以要 +1；这里不显示秒，避免表格列过宽
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

// 进入页面立刻拉第 1 页：管理端是独立路由，没有 keep-alive，每次进来都要重新取数
onMounted(() => load(1))
</script>

<template>
    <div>
        <!-- 工具条：搜索 + 分类筛选 + 查询 + 发布入口，横向排列、窄屏自动换行 -->
        <div class="toolbar">
            <!-- 搜索框只按标题匹配（后端 keyword 只查 title）；回车或清空都立刻重查 -->
            <el-input v-model="keyword" placeholder="搜索标题..." clearable style="width: 220px"
                      @keyup.enter="load(1)" @clear="load(1)"/>
            <!-- 分类切换后回到第 1 页 -->
            <el-select v-model="category" placeholder="全部分类" clearable style="width: 140px" @change="load(1)">
                <!-- 写死的四个分类枚举；key 直接用中文字符串，值也是一样的字符串 -->
                <el-option v-for="item in categories" :key="item" :label="item" :value="item"/>
            </el-select>
            <!-- 手动查询按钮：照顾不习惯按回车的用户 -->
            <el-button @click="load(1)">查询</el-button>
            <!-- 主按钮打开新增弹窗（openAdd 会把整份表单重置） -->
            <el-button type="primary" :icon="Plus" @click="openAdd">发布通知</el-button>
        </div>

        <!-- 列表：v-loading 跟随 loading，border/stripe 让行边界更清楚，长标题用 tooltip 省略 -->
        <el-table :data="list" v-loading="loading" border stripe>
            <!-- 主键列，窄一点；主要给管理员核对数据库记录用 -->
            <el-table-column prop="id" label="ID" width="70"/>
            <!-- 标题最长，给足 min-width；show-overflow-tooltip 保证超长标题悬停可看全 -->
            <el-table-column prop="title" label="标题" min-width="260" show-overflow-tooltip/>
            <!-- 分类列直接显示中文字符串，不需要查字典表 -->
            <el-table-column prop="category" label="分类" width="90"/>
            <!-- 置顶列：自定义单元格，放一个开关 -->
            <el-table-column label="置顶" width="80">
                <template #default="{row}">
                    <!-- 单向绑定（:model-value）+ 手动提交，见 toggleTop() 的注释 -->
                    <el-switch :model-value="row.top === 1" @change="value => toggleTop(row, value)"/>
                </template>
            </el-table-column>
            <!-- 发布人：自由文本，如「教务处」「学生处」 -->
            <el-table-column prop="publisher" label="发布人" width="120"/>
            <!-- 发布时间列：库里是 datetime，这里统一格式化后展示 -->
            <el-table-column label="发布时间" width="160">
                <template #default="{row}">{{ formatTime(row.publishTime) }}</template>
            </el-table-column>
            <!-- 操作列固定在右侧，横向滚动时始终可见 -->
            <el-table-column label="操作" width="150" fixed="right">
                <template #default="{row}">
                    <!-- 编辑：把该行字段填进 form（正文缺失时为空串） -->
                    <el-button link type="primary" :icon="Edit" @click="openEdit(row)">编辑</el-button>
                    <!-- 删除：带二次确认，删完按剩条数决定是否退页 -->
                    <el-button link type="danger" :icon="Delete" @click="remove(row.id)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <!-- 分页条：贴右对齐；current-change 把新页码直接传给 load() -->
        <div class="pager">
            <!-- v-model:current-page 与 page 双向绑定，page 变化也会同步高亮页码 -->
            <el-pagination v-model:current-page="page" :page-size="pageSize" :total="total"
                           layout="total, prev, pager, next" background @current-change="load"/>
        </div>

        <!-- destroy-on-close：每次打开都重建 RichTextEditor，避免上一次的正文/工具栏状态残留 -->
        <el-dialog v-model="dialog" :title="form.id ? '编辑通知' : '发布通知'" width="860px"
                   :close-on-click-modal="false" destroy-on-close>
            <!-- 表单区：label 定宽 80px，保证三行标签左对齐 -->
            <el-form label-width="80px">
                <!-- 标题：required 只是红星的视觉提示，真正校验在 save() 里 -->
                <el-form-item label="标题" required>
                    <!-- maxlength 与后端 120 字限制对齐，防止提交后才被 400 打回 -->
                    <el-input v-model="form.title" maxlength="120" placeholder="通知标题"/>
                </el-form-item>
                <!-- 分类 / 发布人 / 置顶 三项一行放，用 flex 排布，窄屏可以横向挤一挤 -->
                <div class="form-row">
                    <!-- 分类：必填，取值受限于 categories 数组 -->
                    <el-form-item label="分类" required>
                        <el-select v-model="form.category" style="width: 160px">
                            <!-- 与工具条共用同一份分类常量，避免两处枚举漂移 -->
                            <el-option v-for="item in categories" :key="item" :label="item" :value="item"/>
                        </el-select>
                    </el-form-item>
                    <!-- 发布人：可不填，后端有兜底；限 50 字是显示宽度考虑 -->
                    <el-form-item label="发布人">
                        <el-input v-model="form.publisher" maxlength="50" style="width: 180px"/>
                    </el-form-item>
                    <!-- 置顶：这里用 v-model 双向绑定布尔，提交时后端自己转 0/1 -->
                    <el-form-item label="置顶">
                        <el-switch v-model="form.top"/>
                    </el-form-item>
                </div>
                <!-- 正文：必填，空标签不算内容，save() 里剥标签判空 -->
                <el-form-item label="正文" required>
                    <!-- 富文本：图片上传走 utils/quillSetup.js 的 createImageUploader() -->
                    <rich-text-editor v-model="form.content" :height="300" placeholder="请输入通知正文..."/>
                </el-form-item>
            </el-form>
            <!-- 底部按钮：取消直接关弹窗（不重置表单，下次 open 时会被覆盖），保存走 save() -->
            <template #footer>
                <el-button @click="dialog = false">取消</el-button>
                <el-button type="primary" :loading="saving" @click="save">保存</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<style scoped>
/* 工具条：flex 换行布局，间距 10px，与下方表格留 12px 距离 */
.toolbar {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
    margin-bottom: 12px;
}

/* 分类/发布人/置顶同一行：顶部对齐，因为 el-form-item 自带下边距，居中会显得错位 */
.form-row {
    display: flex;
    align-items: flex-start;
    gap: 10px;
}

/* 分页条靠右：Element Plus 的 total 文案与被分页按钮同排，视觉上跟表格右边界对齐 */
.pager {
    display: flex;
    justify-content: flex-end;
    margin-top: 14px;
}
</style>
