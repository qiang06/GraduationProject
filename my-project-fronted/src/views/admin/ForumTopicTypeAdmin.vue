<!--
  管理后台 → 论坛 → 分类管理。
  分类的三个关键字段（见 AGENTS.md 3.1 / 坑 12、13、17）：
  - code：稳定标识（2-32 位小写字母/数字/下划线），**创建后不可改**，前端编辑时禁用输入框，
    后端也不接受 update 里的 code；发帖时的 extra 字段与它无关，靠 type id 关联。
  - anonymous：该分类是否匿名展示（表白墙），不是把 uid 置空，而是列表里对他人隐藏 uid。
  - color：列表/详情里 TopicTag 的配色。
  分类列表由父组件 AdminForum 传入；增删改成功后 emit('update')，让父级重新拉 types，
  这样帖子管理里的分类下拉也能立刻看到新分类。分类下还有帖子时后端拒绝删除（返回 400）。
  本组件刻意「无本地列表副本」：表格直接渲染 props.types，所有增删改都落库后由父级重拉，
  避免父级和子组件各存一份、刷新时机不一时出现两份不一致的数据。
-->
<script setup>
import {reactive} from 'vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import {Delete, Edit, Plus} from '@element-plus/icons-vue'
import {apiAdminTypeCreate, apiAdminTypeDelete, apiAdminTypeUpdate} from '@/net/api'

// props 变量本身在脚本里没有被读取（模板直接用解构出来的 types），保留 props 名是为了和其它
// 管理端组件写法一致，也方便以后需要校验/转换时改在这里
const props = defineProps({
    // 全部分类（父组件 AdminForum 拉好后传入），本组件只渲染，不自己发 GET
    types: Array
})

// 唯一的对外事件：数据变了，请父组件重新拉分类列表
const emit = defineEmits(['update'])

// 弹窗状态：mode 决定标题与提交路径（create / update），form 是一份拷贝而不是 row 引用
// 必须是拷贝：直接绑 row 的话，编辑弹窗里一改表格就跟着变，点「取消」也回不去
const dialog = reactive({
    // 弹窗显隐，由「新建分类」按钮与弹窗底部「取消/保存」共同控制
    visible: false,
    // 'create' | 'update'，同时决定标题文案与 save() 走哪个接口
    mode: 'create',
    // 当前编辑的表单快照，字段是 code/name/desc/color/anonymous（update 时多一个 id）
    form: {}
})

/** 新建：给一份干净初值（默认颜色用 Element Plus 主色） */
function openCreate() {
    // 显式指定 create：用户可能刚编辑完一行，mode 还停在 update
    dialog.mode = 'create'
    // 每次新建都给全新对象，不复用上一次的表单残值（尤其是上一轮的 code/id）
    dialog.form = {code: '', name: '', desc: '', color: '#409eff', anonymous: false}
    // 最后再开弹窗：先备好数据再显示，避免出现一帧空表单
    dialog.visible = true
}

/**
 * 编辑：把 row 拷进 form。
 * anonymous 用 !!row.anonymous 归一化成布尔（后端返回 0/1 时 el-switch 会认成 true，但语义上要是布尔）。
 */
function openEdit(row) {
    // 切到 update，save() 据此走 apiAdminTypeUpdate，弹窗标题也随之变成「编辑分类」
    dialog.mode = 'update'
    // 逐字段拷贝（不用 {...row}）：只取表单需要的 6 个字段，多余字段不带给接口
    dialog.form = {
        // 主键：update 接口靠它定位要改的分类
        id: row.id,
        // code 只带上来做展示（输入框 disabled），提交时故意不传，见 save()
        code: row.code,
        // 名称：唯一被前端强校验的必填项
        name: row.name,
        // 简介：可为空，后端截到 255 字
        desc: row.desc,
        // 颜色：为空时模板里用 #909399 兜底色点
        color: row.color,
        // 归一化成真布尔，避免 0/1 直接进 el-switch
        anonymous: !!row.anonymous
    }
    // 数据准备好后再开弹窗
    dialog.visible = true
}

/** 成功回调：提示 + 关弹窗 + 通知父级刷新（三个接口共用） */
function success(message) {
    // 弹 toast 而不是 alert：管理端连续操作时不想被模态框打断
    ElMessage.success(message)
    // 成功后一定关弹窗，避免用户重复提交
    dialog.visible = false
    // 关键：不自己改 props.types（只读），交给父级重拉，保证「分类管理」和「帖子管理」看到同一份数据
    emit('update')
}

/** 失败回调：只弹提示，弹窗保持打开让用户改（比如 code 重复、分类下有帖子） */
function fail(message) {
    // 用 warning 而非 error：多数失败是业务校验（code 重复、分类非空），不是系统故障
    ElMessage.warning(message)
    // 有意不关弹窗、不清表单：用户可以直接改字段再提交
}

/**
 * 提交：新建和编辑走两个接口，字段也不同。
 * 新建必须带 code（正则与后端 @Pattern 对齐），编辑**故意不带 code** —— 传了后端也会忽略，
 * 不传更能表达「code 不可变」这个约定。
 */
function save() {
    // 前端先挡一次空名称：后端也会校验，但本地拦截能省一次请求、提示更快
    if (!dialog.form.name || !dialog.form.name.trim()) {
        // 只输入空格也算空，所以判空前先 trim
        ElMessage.warning('请填写分类名称')
        // 直接返回，不关弹窗，用户继续填
        return
    }
    // 分成两条路径：新建要校验 code，编辑不传 code
    if (dialog.mode === 'create') {
        // code 规则和实体上的 @Pattern(^[a-z0-9_]{2,32}$) 保持一致；不合法就不发请求，
        // 否则后端返回的报错文案不如本地提示具体
        if (!/^[a-z0-9_]{2,32}$/.test(dialog.form.code || '')) {
            ElMessage.warning('code 只能是小写字母、数字、下划线（2-32 位）')
            return
        }
        // 传副本（{...dialog.form}）：让 api 层随便序列化，不会回头改到弹窗里的对象
        // 回调用箭头函数包一层：success/fail 需要传入自己的提示文案
        apiAdminTypeCreate({...dialog.form}, () => success('创建成功'), fail)
    } else {
        // 编辑：显式列出 5 个字段，**不含 code**，表达「code 建好就不许改」的约定
        apiAdminTypeUpdate({
            // 定位要改的分类
            id: dialog.form.id,
            // 名称可与旧值相同（后端不做重名校验）
            name: dialog.form.name,
            // 简介允许清空成空串
            desc: dialog.form.desc,
            // 颜色可以为空，空值时列表色点回落灰色
            color: dialog.form.color,
            // 布尔值，后端按 0/1 存进 db_topic_type.anonymous
            anonymous: dialog.form.anonymous
        }, () => success('保存成功'), fail)
    }
}

/** 删除分类：确认框里提前说明「分类下还有帖子时不能删除」，实际约束由后端把关 */
function remove(row) {
    // 文案里带分类名，防止在表格里点错行；顺带把后端约束提前告知，减少一次失败往返
    ElMessageBox.confirm(`确定删除分类「${row.name}」吗？分类下还有帖子时不能删除。`, '删除分类', {
        // warning 图标：破坏性操作，视觉上要和人区分开
        type: 'warning'
    }).then(() => {
        // 只有点了「确定」才进这里；POST 用 body {id} 而不是路径参数
        apiAdminTypeDelete(row.id, () => success('删除成功'), fail)
    }).catch(() => {})
    // 空 catch 必须留着：用户点「取消」时 ElMessageBox 会 reject，不吞掉会变成未处理的 Promise rejection
}
</script>

<template>
    <div>
        <div class="section-header">
            <div>
                <div class="title">分类管理</div>
                <div class="desc">code 是稳定标识，创建后不可修改；anonymous 控制该分类是否匿名展示</div>
            </div>
            <!-- 新建走弹窗，列表本身不带行内新增 -->
            <el-button type="primary" :icon="Plus" @click="openCreate">新建分类</el-button>
        </div>

        <!-- 直接渲染 props.types（父组件的数据），本组件不持有列表副本；空分类也会出现在这里 -->
        <el-table :data="types" border>
            <!-- ID 列：排查问题时和后端日志/数据库主键对照用 -->
            <el-table-column prop="id" label="ID" width="70" align="center"/>
            <!-- code 列：发帖时前端用 typeCode 做筛选（lost/activity/confession），所以单独展示出来 -->
            <el-table-column prop="code" label="code" width="140" align="center"/>
            <!-- 名称列：前面带一个颜色圆点，直观看出 TopicTag 会是什么颜色 -->
            <el-table-column label="名称" width="160">
                <template #default="{ row }">
                    <div class="type-name">
                        <!-- 行内 style 而非 class：颜色来自数据（row.color），没法预先写进样式表 -->
                        <span class="dot" :style="{background: row.color || '#909399'}"></span>
                        {{ row.name }}
                    </div>
                </template>
            </el-table-column>
            <!-- 简介可能很长，min-width + show-overflow-tooltip 让它在单行里省略、hover 看全文 -->
            <el-table-column prop="desc" label="简介" min-width="260" show-overflow-tooltip/>
            <!-- 匿名列：用标签而不是复选框，纯展示，改要进编辑弹窗 -->
            <el-table-column label="匿名" width="90" align="center">
                <template #default="{ row }">
                    <!-- 这两个分支是 v-if/v-else 相邻兄弟，中间不能插注释，否则 Vue 的相邻性判断失效 -->
                    <el-tag v-if="row.anonymous" type="warning" size="small">匿名</el-tag>
                    <span v-else>否</span>
                </template>
            </el-table-column>
            <!-- 操作列：编辑打开复用弹窗，删除有自己的确认框 -->
            <el-table-column label="操作" width="160" align="center">
                <template #default="{ row }">
                    <!-- 编辑按钮传整行，openEdit 内部只取需要的字段 -->
                    <el-button size="small" type="primary" :icon="Edit" plain @click="openEdit(row)">编辑</el-button>
                    <!-- 删除是破坏性操作：红色实心 + remove() 里的二次确认 -->
                    <el-button size="small" type="danger" :icon="Delete" @click="remove(row)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <!-- 新建与编辑共用一个弹窗，靠 dialog.mode 切换标题与提交路径 -->
        <el-dialog v-model="dialog.visible" :title="dialog.mode === 'create' ? '新建分类' : '编辑分类'" width="460px">
            <!-- label-position="top"：标签在上、输入框在下，宽字段（简介）更好读 -->
            <el-form label-position="top">
                <el-form-item label="code（稳定标识）">
                    <!-- 编辑时禁用：code 是稳定标识，改了会让前端按 code 的筛选/路由失配 -->
                    <el-input v-model="dialog.form.code" :disabled="dialog.mode === 'update'"
                              placeholder="如 lost / activity / confession"/>
                </el-form-item>
                <el-form-item label="名称">
                    <!-- 名称和颜色同排：颜色属于名称的修饰，放一起比单独一行更直观 -->
                    <div style="display: flex; gap: 10px; width: 100%">
                        <!-- maxlength=20 与后端 TopicTypeCreateVO/UpdateVO 的 @Length(max = 20) 对齐，超出直接截断输入 -->
                        <el-input v-model="dialog.form.name" maxlength="20"/>
                        <!-- 颜色选择器直接写 dialog.form.color，保存后由父级重拉体现到表格色点 -->
                        <el-color-picker v-model="dialog.form.color"/>
                    </div>
                </el-form-item>
                <el-form-item label="简介">
                    <!-- 3 行文本域，maxlength=255 与后端 @Length(max = 255)（db_topic_type.desc 是 varchar(255)）对齐 -->
                    <el-input v-model="dialog.form.desc" type="textarea" :rows="3" maxlength="255"/>
                </el-form-item>
                <el-form-item label="匿名展示">
                    <!-- 影响列表/详情里是否对他人隐藏作者；作者本人始终能看到自己 -->
                    <el-switch v-model="dialog.form.anonymous"/>
                    <!-- 说明文字跟在开关右侧，解释开启后的实际效果 -->
                    <span class="hint">开启后普通用户看不到作者身份（表白墙）</span>
                </el-form-item>
            </el-form>
            <template #footer>
                <!-- 取消只关弹窗，不发请求、不重置表单（下次 openCreate/openEdit 会重建 form） -->
                <el-button @click="dialog.visible = false">取消</el-button>
                <!-- 提交统一走 save()：必填校验、code 校验、create/update 分流都在里面 -->
                <el-button type="primary" @click="save">保存</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<style scoped>
/* 页头：标题在左、按钮在右；flex-start 让按钮与标题顶线齐平而不是垂直居中 */
.section-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    gap: 16px;
    margin-bottom: 12px;
}

/* 区块标题：加粗 16px，和表格内容的 14px 正文拉开层级 */
.title {
    font-weight: 700;
    font-size: 16px;
    color: var(--el-text-color-primary);
}

/* 说明文字：次要色 + 12px，弱化处理，不与标题抢注意力 */
.desc {
    margin-top: 4px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 名称单元格：色点 + 文字横排并垂直居中 */
.type-name {
    display: flex;
    align-items: center;
    gap: 8px;
}

/* 分类色点：8px 圆点；flex:none 防止在窄列里被压扁成椭圆 */
.dot {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    flex: none;
}

/* 弹窗里的补充说明：跟在 el-switch 右边，字号与副标题一致 */
.hint {
    margin-left: 10px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}
</style>
