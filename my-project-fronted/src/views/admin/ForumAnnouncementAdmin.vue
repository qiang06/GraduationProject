<!--
  管理后台 → 论坛 → 论坛公告。
  db_forum_announcement 是**单行配置**（id 固定 1），后端 saveAnnouncement 用 saveOrUpdate，
  所以这里没有「新增/删除」，只有读取 + 覆盖保存（AGENTS.md 坑 32）。
  正文是富文本：入库和读取都过 ContentSanitizer 白名单，帖子广场用 v-html 渲染；
  但「是否为空」必须按纯文本判断 —— `<p><br></p>` 这种只有标签的内容不算填了内容，
  所以下面有个 plainText() 做一次去标签（前端先挡一道，后端也会返回 400「公告内容不能为空」）。
  富文本用 RichTextEditor，图片上传走 utils/quillSetup.js 的 createImageUploader()（见坑 35）。
  组件结构很薄：form 是唯一的可写状态，origin 只存服务端回的更新时间做只读展示，
  load() 在挂载时读一次，save() 成功后重新 load 一遍来刷新「上次更新」文案。
-->
<script setup>
import {computed, onMounted, reactive, ref} from 'vue'
import {ElMessage} from 'element-plus'
import {Refresh, Promotion} from '@element-plus/icons-vue'
import RichTextEditor from '@/components/RichTextEditor.vue'
import {apiAdminAnnouncement, apiAdminAnnouncementSave} from '@/net/api'

// 编辑中的表单；title 给个默认值「论坛公告」，后端也有同样的兜底
const form = reactive({
    // 公告标题，后端 @Size 限 50 字，模板里 maxlength 保持一致
    title: '论坛公告',
    // 公告正文 HTML 字符串，双向绑定到 RichTextEditor；提交前只按纯文本判空，不做净化
    content: ''
})
// 服务端记录的最近更新时间（只读，用于顶部「上次更新」文案）
const origin = reactive({
    // ISO 或 'yyyy-MM-dd HH:mm:ss' 字符串；null 表示表里还没有记录（后端返回 data:null）
    updateTime: null
})
// 首次读取的 loading，挂在根节点 v-loading 上，避免读接口回来前先渲染空表单造成闪烁
const loading = ref(false)
// 保存中的 loading，同时驱动「保存公告」按钮的转圈与「重新读取」的禁用
const saving = ref(false)

/** 「上次更新」展示文本：没有记录或时间串解析不了时统一显示「尚未发布过」 */
const updateTimeText = computed(() => {
    // 后端没数据或字段为空：直接给兜底文案，不要显示 1970
    if (!origin.updateTime) return '尚未发布过'
    // 交给 Date 解析；MySQL datetime 的字符串前端各浏览器都能吃
    const date = new Date(origin.updateTime)
    // 解析失败得到 Invalid Date，getTime() 是 NaN，这种情况也当「没发布过」处理
    if (Number.isNaN(date.getTime())) return '尚未发布过'
    // 补零工具：个位数月份/日期补成两位，保证「2025-08-09」这种定宽外观
    const pad = n => String(n).padStart(2, '0')
    // getMonth() 从 0 起算所以要 +1；到分钟即可，公告不需要秒级精度
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
})

/**
 * 粗略去标签取纯文本：只为判空，不做完整解析。
 * &nbsp; 要单独还原成空格，否则 Quill 输出 `<p>&nbsp;</p>` 会被当成有内容。
 *
 * @param html 富文本 HTML 字符串，可能为 null/undefined
 * @return 去掉标签与不换行空格后的纯文本（已 trim）
 */
function plainText(html) {
    // 空值统一成空串，后面链式 replace 才不会抛错
    return (html || '')
        // 用正则粗暴剥掉所有标签：判空场景不需要 DOM 解析，也不关心嵌套
        .replace(/<[^>]+>/g, '')
        // 把 HTML 实体空格还原成普通空格，否则 trim 不掉「只有空格」的内容
        .replace(/&nbsp;/g, ' ')
        // 去掉首尾空白（含换行），只剩空白就算空内容
        .trim()
}

/**
 * 读取当前公告。
 * 后端在表里没数据时返回 data:null（不是 404），所以这里要判空并保留表单的默认值。
 */
function load() {
    // 进入读取态，根节点遮罩出现，防止管理员在旧内容上误改
    loading.value = true
    // 两个回调：成功时先解锁再填表单，失败时解锁并弹后端给的错误文案
    apiAdminAnnouncement(data => {
        // 先解锁：后面即使 return 也不会让遮罩卡住
        loading.value = false
        // 表里还没有记录（单行配置未初始化）：保留默认标题与空正文，让管理员直接录入
        if (!data) return
        // 标题缺失时回落默认值，避免输入框空白导致保存被前端校验拦下
        form.title = data.title || '论坛公告'
        // 正文缺失时置空串，防止 undefined 传给富文本组件
        form.content = data.content || ''
        // 更新时间缺失时置 null，computed 会显示「尚未发布过」
        origin.updateTime = data.updateTime || null
    }, message => {
        // 读取失败也要解锁，否则整个面板一直被遮罩盖住没法操作
        loading.value = false
        // 原样展示后端错误（常见是 token 过期 / 非管理员 403）
        ElMessage.warning(message)
    })
}

/** 保存公告：标题 ≤50 字（与后端 @Size 一致），正文按纯文本判空，成功后重新读取刷新「上次更新」 */
function save() {
    // 标题只输空格视为未填，trim 后判空
    if (!form.title.trim()) {
        // 早退，不浪费一次请求
        ElMessage.warning('请填写公告标题')
        // 中断保存
        return
    }
    // 正文按纯文本判空：`<p><br></p>`、`<p>&nbsp;</p>` 都算空，与后端判空口径一致
    if (!plainText(form.content)) {
        // 提示语与后端 400 文案一致，避免管理员困惑
        ElMessage.warning('请填写公告内容')
        // 中断保存
        return
    }
    // 校验通过后上锁，防连点造成两次覆盖写
    saving.value = true
    // 标题提交 trim 后的值（去掉手误空格），正文原样提交（HTML 里的空白有意义）
    apiAdminAnnouncementSave({title: form.title.trim(), content: form.content}, () => {
        // 先解锁，再提示，按钮不会出现「提示已出但还在转」的错觉
        saving.value = false
        // 说明生效范围：帖子广场是另一个页面，需要刷新才能看到新公告
        ElMessage.success('论坛公告已保存，帖子广场刷新后即可看到')
        // 重新读一次，让 updateTime 变成服务端刚写的时间（不能本地取 now，容器是 UTC）
        load()
    }, message => {
        // 失败解锁，管理员改完可以再点
        saving.value = false
        // 后端 @Size/@NotBlank 的报错文案直接弹出
        ElMessage.warning(message)
    })
}

// 挂载即读取：管理端是独立路由、没有 keep-alive，每次进来都要拿最新的库内容
onMounted(load)
</script>

<template>
    <!-- 根节点挂 loading：读取期间整块区域出现遮罩，避免在旧内容上改动 -->
    <div v-loading="loading">
        <!-- 标题区：左边是标题+说明，右边是更新时间与两个操作按钮 -->
        <div class="section-header">
            <div>
                <!-- 面板标题，与左侧菜单「论坛公告」对应 -->
                <div class="title">论坛公告</div>
                <!-- 说明生效位置（帖子广场右上角卡片）和刷新后才可见的行为，减少「保存了没反应」的误解 -->
                <div class="desc">展示在帖子广场右上角的公告卡片，支持富文本；保存后立即生效，前端刷新即可看到</div>
            </div>
            <div class="header-actions">
                <!-- 只读展示服务端记录的更新时间，值来自 computed，本地不可编辑 -->
                <span class="update-time">上次更新：{{ updateTimeText }}</span>
                <!-- 重新读取：放弃本地未保存的改动，拉一遍库里的最新内容；保存中禁用避免覆盖刚提交的结果 -->
                <el-button :icon="Refresh" :disabled="saving" @click="load">重新读取</el-button>
                <!-- 保存：loading 跟随 saving，避免连点重复覆盖写 -->
                <el-button type="primary" :icon="Promotion" :loading="saving" @click="save">保存公告</el-button>
            </div>
        </div>

        <!-- 编辑区外框：只做视觉分组（浅边框 + 圆角），没有业务含义 -->
        <div class="editor-box">
            <!-- 表单：label 定宽 70px，标题与正文两行标签左对齐 -->
            <el-form label-width="70px">
                <!-- 标题项：required 只是红星提示，真正校验在 save() 里 -->
                <el-form-item label="标题" required>
                    <!-- maxlength=50 与后端 @Size(max=50) 对齐；show-word-limit 让管理员看到剩余字数 -->
                    <el-input v-model="form.title" maxlength="50" show-word-limit
                              placeholder="论坛公告" style="max-width: 320px"/>
                </el-form-item>
                <!-- 正文项：必填，空标签不算内容 -->
                <el-form-item label="正文" required>
                    <!-- :height 是编辑器内容区高度；内容以 HTML 字符串双向绑定 -->
                    <rich-text-editor v-model="form.content" :height="300"
                                      placeholder="请输入公告正文，支持加粗、列表、链接和图片..."/>
                </el-form-item>
                <!-- 表单到此为止：保存按钮只在右上角 header-actions 里出现一次，这里不再放提交按钮，避免同一个动作两个入口 -->
            </el-form>
        </div>
    </div>
</template>

<style scoped>
/* 标题栏：左右两端对齐；顶部对齐是因为右侧按钮组比左侧文案高，居中对齐会显得标题下坠 */
.section-header {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
    gap: 16px;
    margin-bottom: 12px;
}

/* 面板标题：加粗放大一号，与 Element Plus 的默认正文形成层级 */
.title {
    font-weight: 700;
    font-size: 16px;
    color: var(--el-text-color-primary);
}

/* 说明文字：小一号 + 次要色，视觉上弱于标题，不与标题抢视线 */
.desc {
    margin-top: 4px;
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 右侧操作组：不换行、不收缩，保证「重新读取 / 保存公告」在窄屏也并排完整显示 */
.header-actions {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-shrink: 0;
}

/* 更新时间文案：与说明文字同色同字号，属于辅助信息 */
.update-time {
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

/* 编辑区外框：底部内边距只留 4px，抵消表单最后一项自带的下边距，避免底部多出一块空白 */
.editor-box {
    border: 1px solid var(--el-border-color-light);
    border-radius: 8px;
    padding: 16px 16px 4px;
    background: var(--el-bg-color);
}

/* 窄屏（管理端侧栏占位后内容区常小于 900px）：标题栏改为纵向，按钮组允许换行 */
@media (max-width: 900px) {
    .section-header {
        /* 改纵向后左右分布失效，必须用 stretch 让按钮组撑满整行，否则仍按内容宽度挤在左上角 */
        flex-direction: column;
        align-items: stretch;
    }

    /* 允许换行：否则两个按钮在 320px 左右的内容区里会被 flex 压成半宽，文字被截断 */
    .header-actions {
        flex-wrap: wrap;
    }
}
</style>
