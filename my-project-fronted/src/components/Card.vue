<!--
  通用「带标题的卡片」容器。
  首页 / 侧栏的小模块统一用它套一层：标题左侧是图标，右侧是灰色说明文字，下方是插槽内容。
  不传 title 时连表头一起不渲染，退化成带边框的普通盒子。
-->
<script setup>
defineProps({
    /** 标题左侧的 Element Plus 图标组件（对象形式，配合 <component :is>) */
    icon: Object,
    /** 卡片标题；为空则不显示表头 */
    title: String,
    /** 表头右侧的补充说明（如「共 12 条」） */
    desc: String
})
</script>

<template>
    <div class="card">
        <div v-if="title" class="card-header">
            <div>
                <el-icon style="margin-right: 3px;translate: 0 2px">
                    <component :is="icon"/>
                </el-icon>
                {{ title }}
            </div>
            <div>{{ desc }}</div>
        </div>
        <slot/>
    </div>
</template>

<style scoped>
.card {
    border-radius: 5px;
    border: solid 1px var(--el-border-color);
    background-color: var(--el-bg-color);
    box-sizing: border-box;
    min-height: 20px;
    padding: 10px;
}

.card-header {
    border-bottom: solid 1px var(--el-border-color);
    padding-bottom: 5px;
    margin-bottom: 10px;

    /* 左标题右说明的一行布局 */
    & > :first-child {
        font-size: 18px;
        font-weight: bold;
    }

    & > :last-child {
        font-size: 13px;
        color: grey;
    }
}
</style>
