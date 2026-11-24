<!--
  管理后台 → 校园服务（/admin/campus）。
  只是个 tab 容器，三块内容分别是通知 / 课程表 / 图书馆，各自封装在同级文件里：
  CampusNoticeAdmin / CampusCourseAdmin / CampusLibraryAdmin。
  这里的 el-tabs 默认不销毁非激活面板（lazy 未开），所以首次点开某个 tab 才会挂载子组件、
  各自在 onMounted 里拉数据；来回切换不会重复请求，除非子组件自己带刷新按钮。
  对应后端接口全部在 /api/admin/campus/**（需 ROLE_admin），普通用户直接打会 403。
-->
<script setup>
import {ref} from 'vue'
import CampusNoticeAdmin from './CampusNoticeAdmin.vue'
import CampusCourseAdmin from './CampusCourseAdmin.vue'
import CampusLibraryAdmin from './CampusLibraryAdmin.vue'

// 当前 tab：'notices' 通知 / 'courses' 课程表 / 'library' 图书馆
const active = ref('notices')
</script>

<template>
    <div class="campus-admin">
        <!-- 标题旁明确写清「本地维护」，避免被当成对接了学校教务/图书馆系统（AGENTS.md 坑 23） -->
        <div class="page-title">校园服务管理</div>
        <div class="page-hint">通知、课程表和图书馆数据均由管理员在本地维护，不依赖学校接口</div>
        <el-tabs v-model="active" class="campus-tabs">
            <el-tab-pane label="通知管理" name="notices">
                <campus-notice-admin/>
            </el-tab-pane>
            <el-tab-pane label="课程表" name="courses">
                <campus-course-admin/>
            </el-tab-pane>
            <el-tab-pane label="图书馆" name="library">
                <campus-library-admin/>
            </el-tab-pane>
        </el-tabs>
    </div>
</template>

<style scoped>
.campus-admin {
    background: var(--el-bg-color);
    border-radius: 8px;
    padding: 18px 20px 20px;
}

.page-title {
    font-size: 20px;
    font-weight: 700;
    color: var(--el-text-color-primary);
}

.page-hint {
    margin-top: 4px;
    font-size: 13px;
    color: var(--el-text-color-secondary);
}

.campus-tabs {
    margin-top: 12px;
}
</style>
