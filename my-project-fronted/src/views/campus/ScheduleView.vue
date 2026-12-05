<!--
  我的课程表（/index/schedule）。
  数据是**个人课表**（db_course.uid = 当前用户），用户只能增删改查自己的；管理员在
  /admin/campus 的「课程表」tab 里只能查看 + 删除，见 AGENTS.md 坑 24。
  两种视图共用同一份 courses：
  - 周视图：CSS Grid 显式定位（列 = weekday+1，行 = startSection+1，跨 span 个节次），
    第 1 行/列留给表头；课程卡片绝不能参与自动排布，否则节次会错位（坑 24）。
  - 列表视图：按星期分组（computed grouped），组内按开始节次排序。
  字段取值：weekday 1-7、startSection/endSection 1-12、weeks 是自由文本（如「1-16周」，
  后端不解析周次），color 只影响显示。
-->
<script setup>
import {computed, onMounted, reactive, ref} from 'vue'
import {Delete, Edit, Plus} from '@element-plus/icons-vue'
import LightCard from '@/components/LightCard.vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import {apiCampusCourseDelete, apiCampusCourseSave, apiCampusCourses} from '@/net/api'

// 星期取值必须与后端 db_course.weekday 一致：1=周一 … 7=周日
// 这个 value 兼任周视图的列号：gridColumn = value + 1（第 1 列留给「节次」表头），见 courseStyle()
const weekdays = [
    {value: 1, label: '周一'},
    {value: 2, label: '周二'},
    {value: 3, label: '周三'},
    {value: 4, label: '周四'},
    {value: 5, label: '周五'},
    // 周末两天同样可选：大学有周末的实验课/重修课，不能像中学课表那样把周六周日藏掉
    {value: 6, label: '周六'},
    {value: 7, label: '周日'}
]
// 每天最多 12 节（后端 startSection/endSection 的校验上限也是 12）
// 用 Array.from 生成 1..12：节次上限只写在这一处，以后改数字不用去数列iteral
const sections = Array.from({length: 12}, (_, i) => i + 1)
// 课程色板：仅前端使用，DB 里存的是 #RRGGBB 字符串
// 顺序即 el-color-picker 预置色块的顺序；后端不校验色值，填错只会显示成默认色
const colors = ['#409EFF', '#67C23A', '#E6A23C', '#F56C6C', '#9B59B6', '#1ABC9C', '#909399', '#FF7F50']

// 当前用户的全部课程；列表接口不分页（一学期十几门一次取回），按星期分组在前端算
const courses = ref([])
// 列表加载态，交给 v-loading 盖住内容区；首次进入、保存后、删除后都会走一遍
const loading = ref(false)
// 视图模式：grid = 周视图，list = 列表
const view = ref('grid')
// 新增/编辑弹窗显隐；form.id 有值即为编辑
const dialog = ref(false)
// 保存中：绑到「保存」按钮的 :loading，防连点（连点新增会插出两条一模一样的课）
const saving = ref(false)

/** 表单初值工厂：每次打开弹窗都取一份新的，避免上一次的残留字段带进来 */
const emptyForm = () => ({
    // 字段与 db_course 的列一一对应，顺序照着表结构排，方便和 SQL 对照着查问题
    id: null,            // null = 新增；有值 = 编辑（后端 /courses/save 按它决定 INSERT 还是 UPDATE）
    name: '',
    teacher: '',
    location: '',
    // 下面三行是周视图定位的唯一依据，必须给合法默认值，否则新建的课直接落在网格外
    weekday: 1,          // 默认周一，绝大多数排课都在工作日
    startSection: 1,
    endSection: 2,       // 默认连排两节，贴合大学课程最常见的排法
    // 最后三项只影响展示：周次原样回显、颜色仅前端用、备注只出现在列表视图
    weeks: '1-16周',      // 周次是自由文本，后端不解析，只原样展示
    color: '#409EFF',    // 与 Element Plus 主色一致，新增的课一眼能认出来
    note: ''
})

// 编辑用表单（reactive 直接绑 v-model，保存后再回填）
// 用 reactive 而非 ref：模板里写 form.name 比 form.value.name 短，且 Object.assign 能整体覆盖
const form = reactive(emptyForm())

// 列表视图的数据：每天一个分组，组内按开始节次升序（周视图不依赖这个顺序）
const grouped = computed(() => weekdays.map(day => ({
    ...day,   // 展开 {value,label}，模板里直接用 day.label / day.value
    // filter 返回的是新数组，后面的 sort 只打乱这个临时数组，不会影响 courses 的原始顺序
    items: courses.value.filter(course => course.weekday === day.value)
        .sort((a, b) => a.startSection - b.startSection)
})))

/** 拉取当前用户的全部课程（接口不分页，一学期也就十几门） */
function load() {
    // 先置 loading：遮罩期间用户点不到网格，顺带挡住重复触发的请求
    loading.value = true
    // 接口是回调式封装（success/failure 两个回调），不返回 Promise，所以这里没法用 await
    apiCampusCourses(data => {
        // data 可能为 null（用户还没建过课表），兜底成空数组，模板里 courses.length 才不会报错
        courses.value = data || []
        // 成功分支必须复位 loading，否则遮罩会一直盖着页面
        loading.value = false
    }, message => {
        // 失败分支同样要复位：否则报错后页面永远停在加载态，用户看不出发生了什么
        loading.value = false
        // message 来自后端 RestBean.message，已经是可直接展示的中文，这里只 toast 不弹框
        ElMessage.warning(message)
    })
}

/** 新增：先把表单恢复成空值（id=null），标题随之变成「添加课程」 */
function openAdd() {
    // 整体覆盖而不是逐字段清空：至少漏清一个字段的概率为零
    Object.assign(form, emptyForm())
    // 打开弹窗；标题由模板里的 form.id 真假决定，此处刚置 null，所以显示「添加课程」
    dialog.value = true
}

/**
 * 编辑：先铺一层空值再铺课程数据。
 * 这样即使后端返回的对象缺字段（如 note 为 null），表单里也不会残留上一次编辑的旧值。
 */
function openEdit(course) {
    // 两级 Object.assign：空值打底、课程数据覆盖，缺字段自然落到空值而不是旧值
    Object.assign(form, emptyForm(), course)
    // 打开弹窗，此时 form.id 有值，标题变成「编辑课程」并露出底部「删除」
    dialog.value = true
}

/**
 * 保存（新增或更新由 id 决定，同一个接口 /api/campus/courses/save）。
 * 只做两条前端校验：课程名不能空、结束节次不能早于开始节次；
 * 归属校验（只能改自己的课）在 Service 里，越权返回 400。
 */
function save() {
    // 校验一：课程名不能为空白，否则周视图里就是一张没有标题的空卡片
    if (!form.name.trim()) {
        // trim 之后判空，只敲空格也算空
        ElMessage.warning('请填写课程名称')
        return
    }
    // 校验二：结束节次早于开始节次会让 courseStyle 里的 span 算成 0 或负数，卡片直接消失
    if (form.endSection < form.startSection) {
        ElMessage.warning('结束节次不能早于开始节次')
        return
    }
    // 两条校验都过了才置 saving，按钮立刻变 loading，重复点击也发不出第二个请求
    saving.value = true
    // 显式挑字段拼 payload 而不是把 reactive 的 form 直接发过去：能防止以后给 form 加了 UI 专用字段被误传
    const payload = {
        // 主键放第一位：后端 save 只看它决定 INSERT / UPDATE，其余字段两种场景完全一致
        id: form.id || null,   // 空串/undefined 统一归一成 null，后端据此判断新增
        name: form.name,
        teacher: form.teacher,
        location: form.location,
        // 定位三件套（星期 + 起止节次）单独成组，漏传任何一个周视图都会错位
        weekday: form.weekday,
        startSection: form.startSection,
        endSection: form.endSection,
        // 展示类字段放最后：即使传空也只是不显示颜色/备注，不影响课程能否出现在网格里
        weeks: form.weeks,
        color: form.color,
        note: form.note
    }
    // 提交：后端按 id 有无走 INSERT 或 UPDATE，前端不区分两个接口
    apiCampusCourseSave(payload, () => {
        // 先收按钮 loading 再关弹窗，避免弹窗关掉的动画里按钮还在转
        saving.value = false
        dialog.value = false
        // 文案按 form.id 区分；此刻还没重新拉列表，id 仍是提交时的值，判断是准的
        ElMessage.success(form.id ? '课程已更新' : '课程已添加')
        // 重新拉全量：课程接口没有增量返回，直接以服务端数据为准最省心
        load()
    }, message => {
        // 失败只复位按钮，弹窗留着，用户不用把刚填的内容再敲一遍
        saving.value = false
        ElMessage.warning(message)
    })
}

/**
 * 删除课程：先确认再调接口。
 * 弹窗里和列表行里都能删，成功后一并关掉弹窗（编辑态下删的是当前这门课）。
 * .catch(() => {}) 是必需的 —— ElMessageBox 取消时会 reject，不加会抛未处理的 Promise 异常。
 */
function remove(id) {
    // 二次确认：删除是物理删除，没有回收站，必须让用户明确点一下
    ElMessageBox.confirm('确定删除这门课程吗？', '删除课程', {
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        type: 'warning'   // 图标用警告色，与「保存」这类普通操作区分开
    }).then(() => {
        // 只有点了「删除」才会进 then；接口用 body {id} 传参，后端再校验归属
        apiCampusCourseDelete(id, () => {
            ElMessage.success('已删除')
            // 弹窗里也能删，所以统一关一次；列表态下 dialog 本来就是 false，无副作用
            dialog.value = false
            // 重新拉一遍，周视图里那张卡片和列表里的那一行同时消失
            load()
        }, message => ElMessage.warning(message))
    }).catch(() => {})   // 点「取消」或点遮罩都会 reject，这里吞掉，避免控制台报未处理异常
}

/** weekday 数字 → 中文标签（找不到时返回空串，不让页面出现 undefined） */
function weekdayLabel(value) {
    // find + 可选链：value 来自数据库，遇到脏数据（0 或 8）时返回空串而不是抛异常
    return weekdays.find(day => day.value === value)?.label || ''
}

/**
 * 计算周视图里一张课程卡的网格位置。
 * 网格第 1 行是「节次/周一…周日」表头、第 1 列是节次列，所以列要 +1、行也要 +1；
 * span 至少 1，防止 startSection > endSection 的历史数据把格子弹成 0 行而消失。
 * 颜色加 '22' 后缀 = 13% 透明度做底色，左边框用实色。
 */
function courseStyle(course) {
    // 跨几节：Math.max 兜住脏数据，span 为 0 时 grid 会把这张卡从布局里丢掉
    const span = Math.max(1, course.endSection - course.startSection + 1)
    // 必须显式给 gridColumn / gridRow：交给自动排布的话，课程卡会被挤到别的格子（坑 24）
    return {
        // 星期对应列号、节次对应行号；两个都要 +1，因为第 1 列/第 1 行留给了表头
        gridColumn: String(course.weekday + 1),   // +1：第 1 列是「节次」表头
        gridRow: `${course.startSection + 1} / span ${span}`,   // +1：第 1 行是星期表头
        // 底色用「原色 + 22」拼 8 位十六进制，后缀 22 即约 13% 不透明度，比 rgba 少一次色值换算
        background: `${course.color || '#409EFF'}22`,   // 后缀 22 是十六进制 13% 透明度
        borderLeft: `3px solid ${course.color || '#409EFF'}`   // 实色左边框，一眼分清是哪门课
    }
}

// 进入页面就拉一次课表：数据量小，不做骨架屏也不做分页懒加载
onMounted(load)
</script>

<template>
    <!-- 页面根容器：限宽 1100px 居中，宽度不够时由内部 .schedule-scroll 出横向滚动条 -->
    <div class="schedule-page">
        <!-- 页头：左侧标题与统计，右侧视图切换 + 添加课程 -->
        <div class="schedule-head">
            <div>
                <!-- 统计用 courses.length（当前用户全部课程数），不随视图切换变化 -->
                <div class="schedule-title">我的课程表</div>
                <div class="schedule-hint">当前学期 · 共 {{ courses.length }} 门课，点击课程可编辑</div>
            </div>
            <div class="head-actions">
                <!-- 视图切换只改本地 view，不重新请求接口：两种视图共用同一份 courses -->
                <el-radio-group v-model="view" size="small">
                    <!-- value 必须与 v-show 里的 'grid' / 'list' 逐字一致，写错只表现为点了没反应 -->
                    <el-radio-button value="grid">周视图</el-radio-button>
                    <el-radio-button value="list">列表</el-radio-button>
                </el-radio-group>
                <!-- 新增入口常驻页头；空态里另有一个「添加第一门课」，两处都走同一个 openAdd() -->
                <el-button type="primary" :icon="Plus" @click="openAdd">添加课程</el-button>
            </div>
        </div>

        <!-- 内容区：v-loading 只覆盖这一层，弹窗在它外面，不受加载遮罩影响 -->
        <div v-loading="loading">
            <!-- 空态：加载结束且确实一门课都没有时才显示，避免首屏闪一下「还没有课程」 -->
            <div v-if="!loading && courses.length === 0" class="empty">
                <div>还没有课程</div>
                <el-button type="primary" plain :icon="Plus" @click="openAdd">添加第一门课</el-button>
            </div>

            <!-- 周视图：v-show 而非 v-if，切换视图时不销毁网格，避免重新布局造成闪烁 -->
            <div v-show="view === 'grid' && courses.length" class="schedule-scroll">
                <!-- 7 列（周一…周日）+ 1 列节次；用显式 gridColumn/gridRow 定位，见 courseStyle() -->
                <div class="schedule-grid">
                    <!-- 左上角「节次」表头 + 7 个星期表头，统统钉在第 1 行 -->
                    <div class="head-cell" :style="{gridColumn: 1, gridRow: 1}">节次</div>
                    <div v-for="day in weekdays" :key="day.value" class="head-cell"
                         :style="{gridColumn: day.value + 1, gridRow: 1}">{{ day.label }}</div>
                    <!-- 先铺 12×7 个空格子当底纹，课程卡再叠在上面 -->
                    <template v-for="section in sections" :key="section">
                        <!-- 每行最左是节次号；其余 7 格是空白时间槽，只用来画网格线 -->
                        <div class="section-cell"
                             :style="{gridColumn: 1, gridRow: section + 1}">{{ section }}</div>
                        <div v-for="day in weekdays" :key="day.value + '-' + section" class="slot-cell"
                             :style="{gridColumn: day.value + 1, gridRow: section + 1}"></div>
                    </template>
                    <!-- 课程卡放在底纹之后，再叠 z-index:3，保证一定盖在空格子上面 -->
                    <div v-for="course in courses" :key="course.id" class="course-card"
                         :style="courseStyle(course)" @click="openEdit(course)">
                        <!-- 格子里只放课程名 + 地点 + 周次：单行 58px 高，再多就溢出了 -->
                        <div class="course-name">{{ course.name }}</div>
                        <div v-if="course.location" class="course-sub">{{ course.location }}</div>
                        <div v-if="course.weeks" class="course-sub">{{ course.weeks }}</div>
                    </div>
                </div>
            </div>

            <!-- 列表视图：按星期分组，组内按节次排序（排序在 computed grouped 里做） -->
            <div v-show="view === 'list' && courses.length" class="course-list">
                <div v-for="day in grouped" :key="day.value" class="day-group">
                    <!-- 七天的分组标题都渲染出来（哪怕没课），这样能一眼看出哪天是空的 -->
                    <div class="day-title">{{ day.label }}</div>
                    <div v-if="day.items.length === 0" class="day-empty">没课</div>
                    <light-card v-for="course in day.items" :key="course.id" class="course-row">
                        <!-- 左侧时间列：节次 + 周次，宽度固定，多行之间才能对齐 -->
                        <div class="course-time">
                            <!-- 起止节次合成一行（「3-4 节」），比拆两行更省纵向空间 -->
                            <span>{{ course.startSection }}-{{ course.endSection }} 节</span>
                            <span class="course-weeks">{{ course.weeks }}</span>
                        </div>
                        <div class="course-info">
                            <!-- 课程名是这一行的主信息，教师与地点降级成副信息，用 · 串在同一行 -->
                            <div class="course-name">{{ course.name }}</div>
                            <div class="course-sub">
                                <!-- teacher 为空时给占位文案，避免这一列出现一段纯空白 -->
                                {{ course.teacher || '未填写教师' }}
                                <span v-if="course.location">· {{ course.location }}</span>
                            </div>
                            <!-- 备注只在列表视图放得下：周视图格子固定 58px 高，多一行会被裁掉 -->
                            <div v-if="course.note" class="course-note">{{ course.note }}</div>
                        </div>
                        <!-- 行内操作：编辑复用页头那个弹窗，删除要先过二次确认 -->
                        <div class="row-actions">
                            <el-button link type="primary" :icon="Edit" @click="openEdit(course)">编辑</el-button>
                            <el-button link type="danger" :icon="Delete" @click="remove(course.id)">删除</el-button>
                            <!-- 两个 link 按钮自带间距，这里不再补 margin，靠 .row-actions 的 flex: none 守住宽度 -->
                        </div>
                    </light-card>
                </div>
            </div>
        </div>

        <!-- 新增/编辑弹窗：form.id 有值 = 编辑（标题与底部「删除」按钮都据此切换）
             关掉遮罩点击（close-on-click-modal=false）：表单有 8 个字段，误点一下清空代价太高 -->
        <el-dialog v-model="dialog" :title="form.id ? '编辑课程' : '添加课程'" width="560px"
                   :close-on-click-modal="false">
            <el-form label-width="80px">
                <!-- 课程名必填（后端也要求非空）；maxlength 与 db_course.name 的列宽保持一致 -->
                <el-form-item label="课程名称" required>
                    <el-input v-model="form.name" maxlength="80" placeholder="如：高等数学A"/>
                </el-form-item>
                <!-- 教师可选：没填时列表视图显示「未填写教师」，不会出现空白行 -->
                <el-form-item label="教师">
                    <el-input v-model="form.teacher" maxlength="50" placeholder="如：张老师"/>
                </el-form-item>
                <!-- 地点可选；有值时周视图卡片会多显示一行 -->
                <el-form-item label="地点">
                    <el-input v-model="form.location" maxlength="80" placeholder="如：教1-101"/>
                </el-form-item>
                <!-- 星期决定周视图的列，取值必须落在 1..7，所以用下拉而不是手输 -->
                <el-form-item label="星期">
                    <el-select v-model="form.weekday" style="width: 100%">
                        <el-option v-for="day in weekdays" :key="day.value" :label="day.label" :value="day.value"/>
                    </el-select>
                </el-form-item>
                <!-- 节次：开始/结束两个下拉拼一行，跨度 = 结束 - 开始 + 1，由 save() 校验先后顺序 -->
                <el-form-item label="节次" required>
                    <div class="section-row">
                        <!-- 两个下拉各占 46%，剩下的空间刚好留给中间的「至」，整行不换行 -->
                        <el-select v-model="form.startSection" style="width: 46%">
                            <el-option v-for="section in sections" :key="section" :label="`第 ${section} 节`"
                                       :value="section"/>
                        </el-select>
                        <!-- 「至」只是装饰文字，不绑事件；起止顺序反了由 save() 拦下并提示 -->
                        <span>至</span>
                        <el-select v-model="form.endSection" style="width: 46%">
                            <el-option v-for="section in sections" :key="section" :label="`第 ${section} 节`"
                                       :value="section"/>
                        </el-select>
                        <!-- 这里不限制「结束 >= 开始」：单节课（两值相等）是合法的，跨度算式自然得 1 -->
                    </div>
                </el-form-item>
                <!-- 周次是自由文本（「1-16周」「单周」都行）：后端不解析，只负责原样存与展示 -->
                <el-form-item label="周次">
                    <el-input v-model="form.weeks" maxlength="40" placeholder="如：1-16周"/>
                </el-form-item>
                <!-- 颜色只影响显示；predefine 给一组常用色，省得自己调色盘 -->
                <el-form-item label="颜色">
                    <el-color-picker v-model="form.color" :predefine="colors"/>
                </el-form-item>
                <!-- 备注只出现在列表视图，周视图的格子太窄放不下 -->
                <el-form-item label="备注">
                    <el-input v-model="form.note" maxlength="200" placeholder="如：实验课在周四晚上"/>
                </el-form-item>
            </el-form>
            <template #footer>
                <!-- 「删除」只在编辑态出现，与「取消/保存」分居两端，降低误点风险 -->
                <div class="dialog-footer">
                    <el-button v-if="form.id" type="danger" plain @click="remove(form.id)">删除</el-button>
                    <div>
                        <!-- 取消只关弹窗，未保存的改动随 form 一起丢弃（下次 openAdd 会重建表单） -->
                        <el-button @click="dialog = false">取消</el-button>
                        <!-- saving 期间按钮自己禁用，避免连点两下发出两次 /courses/save -->
                        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
                        <!-- 右组固定「取消 + 保存」的顺序，跟 Element Plus 弹窗的通用习惯一致 -->
                    </div>
                </div>
            </template>
        </el-dialog>
        <!-- 页面根节点到此结束：弹窗也挂在这里，用 fixed 定位浮在内容区之上 -->
    </div>
</template>

<style scoped>
/* 页面容器：限宽居中，左右各留 16px；超出部分交给 .schedule-scroll 横向滚动 */
.schedule-page {
    max-width: 1100px;
    margin: 20px auto;
    padding: 0 16px;
}

/* 页头：flex + align-items: flex-end 让标题两行与右侧按钮底对齐，比顶对齐更稳 */
.schedule-head {
    display: flex;
    align-items: flex-end;
    justify-content: space-between;
    gap: 16px;
    /* 与下方内容区留 14px：比 .day-group 的 8px 大，页头才算独立一层 */
    margin-bottom: 14px;
}

/* 主标题：22px/700，颜色用 Element Plus 变量，切深色模式时自动跟随 */
.schedule-title {
    font-size: 22px;
    font-weight: 700;
    color: var(--el-text-color-primary);
}

/* 副标题：13px 次要色，只承载统计与操作提示，不与主标题抢注意力 */
.schedule-hint {
    margin-top: 4px;
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 右侧操作区：视图切换与「添加课程」横排，12px 间距避免两个控件贴在一起 */
.head-actions {
    display: flex;
    align-items: center;
    gap: 12px;
}

/* 周视图滚动容器：网格最小 900px，窄屏靠这里出滚动条，而不是把 7 列压成看不清的细条 */
.schedule-scroll {
    overflow-x: auto;
    padding-bottom: 6px;
}

/* 网格：1 列 54px 的节次 + 7 列等宽星期（minmax 兜住 110px，放得下四五个字的课名）；
   grid-auto-rows 固定 58px，保证「1 节 = 1 行」的高度一致；
   只画上/左边框 + overflow: hidden 裁圆角，右/下边框由各单元格自己画，避免双线 */
.schedule-grid {
    display: grid;
    /* 第 1 列固定 54px 放节次号，后面 7 列给周一…周日；minmax 下限拉开，课名才不至于挤成竖排 */
    grid-template-columns: 54px repeat(7, minmax(110px, 1fr));
    /* 每行 58px 等高，课程卡跨节时靠 span 撑高，不能让它自己按内容算高度 */
    grid-auto-rows: 58px;
    /* 网格总宽 = 54 + 7×110 ≈ 824px，这里抬到 900px，让 .schedule-scroll 在窄屏更早出滚动条 */
    min-width: 900px;
    border-top: 1px solid var(--el-border-color-lighter);
    border-left: 1px solid var(--el-border-color-lighter);
    /* 圆角与 overflow: hidden 必须成对出现，否则四角的课程卡会盖住圆角 */
    border-radius: 6px;
    overflow: hidden;
    background: var(--el-bg-color);
}

/* 表头单元格：浅底 + 加粗，横向滚动时能一直压住下面的课程卡（它是独立的一行格子） */
.head-cell {
    display: flex;
    align-items: center;
    justify-content: center;
    background: var(--el-fill-color-lighter);
    /* 只画右/下两条线：上、左已是 .schedule-grid 的边框，重复画会出现双线 */
    border-right: 1px solid var(--el-border-color-lighter);
    border-bottom: 1px solid var(--el-border-color-lighter);
    font-size: 13px;
    font-weight: 600;
    color: var(--el-text-color-primary);
}

/* 左侧节次号：12px 次要色，故意弱化，别跟课程卡抢视觉焦点 */
.section-cell {
    display: flex;
    align-items: center;
    justify-content: center;
    /* 与 .head-cell 同样只补右/下边框，保证 12×7 的格子线连成一张网 */
    border-right: 1px solid var(--el-border-color-lighter);
    border-bottom: 1px solid var(--el-border-color-lighter);
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 空白时间槽：只有网格线、没有内容，纯当底纹用 */
.slot-cell {
    border-right: 1px solid var(--el-border-color-lighter);
    border-bottom: 1px solid var(--el-border-color-lighter);
}

/* 课程卡：grid item 的 z-index 不需要 position 就生效，用它盖住同格的 .slot-cell；
   3px 外边距是为了让卡片比格子小一圈，网格线不至于被完全盖掉 */
.course-card {
    z-index: 3;
    margin: 3px;
    padding: 4px 7px;
    /* 圆角靠 overflow: hidden 裁，行内文字超出就直接切掉，不出现滚动条 */
    border-radius: 5px;
    overflow: hidden;
    cursor: pointer;
    /* 只过渡 filter：hover 里没有尺寸变化，写 transform 反而会触发多余的重排 */
    transition: filter .15s;
}

/* 悬停轻微压暗而不是放大：缩放会让相邻卡片错位，看着像在抖 */
.course-card:hover {
    filter: brightness(.96);
}

/* 课程名：单行省略，12px 加粗；格子上限宽度约 110px，长名字必须截断 */
.course-name {
    font-size: 12px;
    font-weight: 600;
    color: var(--el-text-color-primary);
    /* nowrap + hidden + ellipsis 三件套必须齐全，少任一条都会换行或直接截断成半个字 */
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
}

/* 卡片副信息（地点/周次）：11px 次要色，同样单行省略，避免第二行把卡片撑出格子 */
.course-sub {
    margin-top: 2px;
    font-size: 11px;
    color: var(--el-text-color-secondary);
    /* 与 .course-name 同样是单行省略；这里是 <div>，缺 nowrap 就会自己折成两行 */
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
}

/* 列表视图：整体纵向排列，七组之间 14px */
.course-list {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

/* 单天分组：标题 + 若干课程行，组内 8px，比组间紧一档以体现层次 */
.day-group {
    display: flex;
    flex-direction: column;
    gap: 8px;
}

/* 分组标题（周几）：加粗主文字色，充当视觉分隔 */
.day-title {
    font-weight: 600;
    color: var(--el-text-color-primary);
}

/* 「没课」占位：13px 次要色，占位但不撑高，保持七组高度接近 */
.day-empty {
    font-size: 13px;
    color: var(--el-text-color-secondary);
    padding: 2px 0;
}

/* 课程行：LightCard 内部改成 flex，时间列 | 信息列 | 操作列三段 */
.course-row {
    display: flex;
    align-items: center;
    gap: 14px;
}

/* 时间列固定 105px 且不参与伸缩：每行的节次文字才能左对齐在同一竖线上 */
.course-time {
    width: 105px;
    flex: none;
    display: flex;
    flex-direction: column;
    /* 节次与周次之间只留 2px：两行都在同一列里，间距太大会显得断成两块 */
    gap: 2px;
    font-size: 13px;
    font-weight: 600;
    color: var(--el-color-primary);
}

/* 周次小字：11px 不加粗，作为节次下方的补充说明 */
.course-weeks {
    font-size: 11px;
    font-weight: 400;
    color: var(--el-text-color-secondary);
}

/* 信息列吃掉剩余宽度；min-width: 0 是省略号生效的前提 ——
   flex 子项默认 min-width: auto，内容过长会反过来把父容器撑开 */
.course-info {
    flex: 1;
    min-width: 0;
}

/* 备注：12px 次要色；列表视图宽度够，正常换行即可，不做省略 */
.course-note {
    margin-top: 2px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
}

/* 行内操作列：不伸缩，宽度由两个 link 按钮决定，避免被信息列挤压 */
.row-actions {
    flex: none;
}

/* 弹窗里的节次行：「第 x 节」下拉 + 「至」 + 下拉，横排铺满一行 */
.section-row {
    display: flex;
    align-items: center;
    gap: 8px;
    width: 100%;
}

/* 弹窗底部：删除在左、取消/保存在右，用 space-between 拉开，降低误点删除的概率 */
.dialog-footer {
    display: flex;
    align-items: center;
    justify-content: space-between;
}

/* 空态：居中竖排，上下留 60px，整体偏灰，视觉上明确表示「这里本该有内容」 */
.empty {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 12px;
    padding: 60px 0;
    /* 用 grey 而不是主题变量：空态要明显「灰下去」，深色模式下也不能变成浅色正文 */
    color: grey;
}

/* 窄屏（<=760px）：手机上一行放不下标题 + 切换 + 按钮，改成纵向堆叠 */
@media (max-width: 760px) {
    /* 页头纵向排列，子项拉满宽度 */
    .schedule-head {
        flex-direction: column;
        align-items: stretch;
    }

    /* 视图切换与「添加课程」分居两端，拇指两点更近 */
    .head-actions {
        justify-content: space-between;
    }
}
</style>
