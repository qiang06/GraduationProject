<!--
  管理后台 → 论坛 → 论坛公告。
  db_forum_announcement 是**单行配置**（id 固定 1），后端 saveAnnouncement 用 saveOrUpdate，
  所以这里没有「新增/删除」，只有读取 + 覆盖保存（AGENTS.md 坑 32）。
  正文是富文本：入库和读取都过 ContentSanitizer 白名单，帖子广场用 v-html 渲染；
  但「是否为空」必须按纯文本判断 —— `<p><br></p>` 这种只有标签的内容不算填了内容，
  所以下面有个 plainText() 做一次去标签（前端先挡一道，后端也会返回 400「公告内容不能为空」）。
  富文本用 RichTextEditor，图片上传走 utils/quillSetup.js 的 createImageUploader()（见坑 35）。
-->
<script setup>
import {computed, onMounted, reactive, ref} from 'vue'
import {ElMessage} from 'element-plus'
import {Refresh, Promotion} from '@element-plus/icons-vue'
import RichTextEditor from '@/components/RichTextEditor.vue'
import {apiAdminAnnouncement, apiAdminAnnouncementSave} from '@/net/api'

// 编辑中的表单；title 给个默认值「论坛公告」，后端也有同样的兜底
const form = reactive({
    title: '论坛公告',
    content: ''
})
// 服务端记录的最近更新时间（只读，用于顶部「上次更新」文案）
const origin = reactive({
    updateTime: null
})
const loading = ref(false)
const saving = ref(false)

/** 「上次更新」展示文本：没有记录或时间串解析不了时统一显示「尚未发布过」 */
const updateTimeText = computed(() => {
    if (!origin.updateTime) return '尚未发布过'
    const date = new Date(origin.updateTime)
    if (Number.isNaN(date.getTime())) return '尚未发布过'
    const pad = n => String(n).padStart(2, '0')
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
})

/**
 * 粗略去标签取纯文本：只为判空，不做完整解析。
 * &nbsp; 要单独还原成空格，否则 Quill 输出 `<p>&nbsp;</p>` 会被当成有内容。
 */
function plainText(html) {
    return (html || '')
        .replace(/<[^>]+>/g, '')
        .replace(/&nbsp;/g, ' ')
        .trim()
}

/**
 * 读取当前公告。
 * 后端在表里没数据时返回 data:null（不是 404），所以这里要判空并保留表单的默认值。
 */
function load() {
    loading.value = true
    apiAdminAnnouncement(data => {
        loading.value = false
        if (!data) return
        form.title = data.title || '论坛公告'
        form.content = data.content || ''
        origin.updateTime = data.updateTime || null
    }, message => {
        loading.value = false
        ElMessage.warning(message)
    })
}

/** 保存公告：标题 ≤50 字（与后端 @Size 一致），正文按纯文本判空，成功后重新读取刷新「上次更新」 */
function save() {
    if (!form.title.trim()) {
        ElMessage.warning('请填写公告标题')
        return
    }
    if (!plainText(form.content)) {
        ElMessage.warning('请填写公告内容')
        return
    }
    saving.value = true
    apiAdminAnnouncementSave({title: form.title.trim(), content: form.content}, () => {
        saving.value = false
        ElMessage.success('论坛公告已保存，帖子广场刷新后即可看到')
        load()
    }, message => {
        saving.value = false
        ElMessage.warning(message)
    })
}

onMounted(load)
</script>

<template>
    <div v-loading="loading">
        <div class="section-header">
            <div>
                <div class="title">论坛公告</div>
                <div class="desc">展示在帖子广场右上角的公告卡片，支持富文本；保存后立即生效，前端刷新即可看到</div>
            </div>
            <div class="header-actions">
                <span class="update-time">上次更新：{{ updateTimeText }}</span>
                <el-button :icon="Refresh" :disabled="saving" @click="load">重新读取</el-button>
                <el-button type="primary" :icon="Promotion" :loading="saving" @click="save">保存公告</el-button>
            </div>
        </div>

        <div class="editor-box">
            <el-form label-width="70px">
                <el-form-item label="标题" required>
                    <el-input v-model="form.title" maxlength="50" show-word-limit
                              placeholder="论坛公告" style="max-width: 320px"/>
                </el-form-item>
                <el-form-item label="正文" required>
                    <!-- :height 是编辑器内容区高度；内容以 HTML 字符串双向绑定 -->
                    <rich-text-editor v-model="form.content" :height="300"
                                      placeholder="请输入公告正文，支持加粗、列表、链接和图片..."/>
                </el-form-item>
            </el-form>
        </div>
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
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

.header-actions {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-shrink: 0;
}

.update-time {
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

.editor-box {
    border: 1px solid var(--el-border-color-light);
    border-radius: 8px;
    padding: 16px 16px 4px;
    background: var(--el-bg-color);
}

@media (max-width: 900px) {
    .section-header {
        flex-direction: column;
        align-items: stretch;
    }

    .header-actions {
        flex-wrap: wrap;
    }
}
</style>
