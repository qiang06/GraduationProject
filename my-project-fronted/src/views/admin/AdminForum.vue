<!--
  管理后台 → 论坛（/admin/forum），三块从上到下排：
  1) ForumAnnouncementAdmin —— 论坛公告（单行配置，帖子广场右上角卡片读它）；
  2) ForumTopicAdmin —— 帖子管理（置顶/锁定/屏蔽/改分类/删除，能看到匿名帖的真实作者）；
  3) ForumTopicTypeAdmin —— 分类管理（code 创建后不可改，分类下有帖子时不能删，见坑 17）。
  分类列表在这里拉一次，用 props 传给帖子管理和分类管理；分类管理改完通过 @update
  回调 loadTypes() 重新拉，保证帖子列表里的分类下拉不会拿到过期数据。
  补充：本组件是「分类数据的唯一持有者」，两个子组件都不自己拉分类——这样改完分类只需
  父级重新拉一次，避免两份副本不同步；公告子组件不依赖分类，所以完全独立、零 props。
-->
<script setup>
import {ref} from 'vue'
import {apiForumTypes} from '@/net/api'
import ForumTopicAdmin from '@/views/admin/ForumTopicAdmin.vue'
import ForumTopicTypeAdmin from '@/views/admin/ForumTopicTypeAdmin.vue'
import ForumAnnouncementAdmin from '@/views/admin/ForumAnnouncementAdmin.vue'

// 分类数组；初值空数组而不是 null，子组件可以直接 v-for / .length 判断
const types = ref([])

/** 拉全部分类（GET /api/forum/types，管理端不需要额外的管理接口） */
function loadTypes() {
    // 后端异常时 data 可能为 null，兜底成空数组，避免子组件的 :types 变成 null 后取 length 报错
    apiForumTypes(data => types.value = data || [])
}

// setup 期间就拉，两个子组件首帧渲染时就能拿到分类数组
loadTypes()
</script>

<template>
    <!-- 三块纵向排布，间隔 28px，视觉上把「公告 / 帖子 / 分类」分成三个独立区块 -->
    <div class="admin-forum">
        <!-- 公告在最上面：这是最常改的一块，且保存后用户刷新即可见 -->
        <forum-announcement-admin/>
        <!-- types 单向传入；分类增删改后由 @update 触发父级重新拉取 -->
        <forum-topic-admin :types="types"/>
        <!-- @update 绑的是父级的 loadTypes：子组件改完分类后，父级重新拉一遍再回灌两处 -->
        <forum-topic-type-admin :types="types" @update="loadTypes"/>
    </div>
</template>

<style scoped>
/* 外层只是纵向布局容器：不设背景与圆角，因为三个子组件各自是独立卡片 */
.admin-forum {
    /* 纵向排列，三块按 DOM 顺序自上而下 */
    display: flex;
    /* 用 gap 而不是给子项加 margin：子组件样式独立，父级统一控制间距更可靠 */
    flex-direction: column;
    /* 28px 比常见的 16px 更松，让三张卡片边界一眼可分 */
    gap: 28px;
}
</style>
