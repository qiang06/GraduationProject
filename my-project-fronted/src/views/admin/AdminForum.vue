<!--
  管理后台 → 论坛（/admin/forum），三块从上到下排：
  1) ForumAnnouncementAdmin —— 论坛公告（单行配置，帖子广场右上角卡片读它）；
  2) ForumTopicAdmin —— 帖子管理（置顶/锁定/屏蔽/改分类/删除，能看到匿名帖的真实作者）；
  3) ForumTopicTypeAdmin —— 分类管理（code 创建后不可改，分类下有帖子时不能删，见坑 17）。
  分类列表在这里拉一次，用 props 传给帖子管理和分类管理；分类管理改完通过 @update
  回调 loadTypes() 重新拉，保证帖子列表里的分类下拉不会拿到过期数据。
-->
<script setup>
import {ref} from 'vue'
import {apiForumTypes} from '@/net/api'
import ForumTopicAdmin from '@/views/admin/ForumTopicAdmin.vue'
import ForumTopicTypeAdmin from '@/views/admin/ForumTopicTypeAdmin.vue'
import ForumAnnouncementAdmin from '@/views/admin/ForumAnnouncementAdmin.vue'

const types = ref([])

/** 拉全部分类（GET /api/forum/types，管理端不需要额外的管理接口） */
function loadTypes() {
    apiForumTypes(data => types.value = data || [])
}

// setup 期间就拉，两个子组件首帧渲染时就能拿到分类数组
loadTypes()
</script>

<template>
    <div class="admin-forum">
        <!-- 公告在最上面：这是最常改的一块，且保存后用户刷新即可见 -->
        <forum-announcement-admin/>
        <!-- types 单向传入；分类增删改后由 @update 触发父级重新拉取 -->
        <forum-topic-admin :types="types"/>
        <forum-topic-type-admin :types="types" @update="loadTypes"/>
    </div>
</template>

<style scoped>
.admin-forum {
    display: flex;
    flex-direction: column;
    gap: 28px;
}
</style>
