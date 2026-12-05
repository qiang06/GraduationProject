<!--
  管理后台 → 校园服务（/admin/campus）。
  只是个 tab 容器，三块内容分别是通知 / 课程表 / 图书馆，各自封装在同级文件里：
  CampusNoticeAdmin / CampusCourseAdmin / CampusLibraryAdmin。
  这里的 el-tabs 默认不销毁非激活面板（lazy 未开），所以首次点开某个 tab 才会挂载子组件、
  各自在 onMounted 里拉数据；来回切换不会重复请求，除非子组件自己带刷新按钮。
  对应后端接口全部在 /api/admin/campus/**（需 ROLE_admin），普通用户直接打会 403。
  补充：本文件只有 3 行逻辑（一个 active 状态 + 三个 import），真正的 CRUD 都在三个子组件里，
  这里不做任何数据校验；把审核逻辑写进本壳组件是个常见误区——它拿不到子组件的表单状态。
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
    <!-- 白色圆角卡片：管理端页面统一用这一层背景，与灰底内容区区分 -->
    <div class="campus-admin">
        <!-- 标题旁明确写清「本地维护」，避免被当成对接了学校教务/图书馆系统（AGENTS.md 坑 23） -->
        <div class="page-title">校园服务管理</div>
        <!-- 副标题：把「非实时对接」这条边界写在界面上，答辩演示时也能当场解释 -->
        <div class="page-hint">通知、课程表和图书馆数据均由管理员在本地维护，不依赖学校接口</div>
        <!-- v-model 绑定 active，切 tab 只改这一个状态；没有 :key，切换不会重建面板 -->
        <el-tabs v-model="active" class="campus-tabs">
            <!-- name 必须与 active 的取值完全一致，否则高亮对不上（label 只是显示文案，可随意改） -->
            <el-tab-pane label="通知管理" name="notices">
                <!-- 子组件首次点开才挂载，自己在 onMounted 里拉通知列表 -->
                <campus-notice-admin/>
            </el-tab-pane>
            <el-tab-pane label="课程表" name="courses">
                <!-- 课程表子组件：只读 + 删除，新增/修改由学生本人在 /index/schedule 做 -->
                <campus-course-admin/>
            </el-tab-pane>
            <el-tab-pane label="图书馆" name="library">
                <!-- 图书馆子组件：上传电子书受 50MB 与 EPUB/PDF 良构性校验限制（见坑 28/33） -->
                <campus-library-admin/>
            </el-tab-pane>
        </el-tabs>
    </div>
</template>

<style scoped>
/* 卡片容器：白底 + 8px 圆角 + 三段内边距（上 18、左右 20、下 20），与其它管理页保持一致 */
.campus-admin {
    /* 用主题背景色，深色模式下自动切换，不写死 #fff */
    background: var(--el-bg-color);
    /* 8px 圆角与管理端其他卡片统一，改这里要同步改 AdminUser/AdminForum */
    border-radius: 8px;
    /* 上 18px 比左右略小：标题行本身有行高留白，避免视觉上空太多 */
    padding: 18px 20px 20px;
}

/* 页面主标题：20px 加粗，比 el-tabs 的 tab 文字高一档 */
.page-title {
    /* 20px：管理端二级标题的固定字号 */
    font-size: 20px;
    /* 700 字重让标题在灰底上足够跳出来 */
    font-weight: 700;
    /* 主文本色，深色模式下自动变浅 */
    color: var(--el-text-color-primary);
}

/* 副标题（边界说明）：小字 + 次要色，降低存在感但不消失 */
.page-hint {
    /* 与标题留 4px，紧贴但不断开 */
    margin-top: 4px;
    /* 13px 比正文小一号，明确是说明文字 */
    font-size: 13px;
    /* 次要色，弱化 */
    color: var(--el-text-color-secondary);
}

/* tab 区域与标题块之间留 12px，避免 tab 下划线紧贴副标题 */
.campus-tabs {
    /* 12px 间距 */
    margin-top: 12px;
}
</style>
