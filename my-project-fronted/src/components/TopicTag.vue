<!--
  分类标签：帖子列表/详情里显示「失物招领」「经验分享」这类彩色小标签。
  颜色不写死，取自分类自身配置（db_topic_type.color），
  通过与白色混合出的两种透明度做「浅底 + 半透明描边」，所以任何色值都好看。
-->
<script setup>
import {computed} from 'vue'
import {useStore} from '@/store'

const props = defineProps({
    /** db_topic_type.id；传错或分类已删时标签整体不渲染 */
    type: Number
})

const store = useStore()
// 分类信息来自 store.forum.types（应用启动时拉一次），找不到返回 null
const info = computed(() => store.findTypeById(props.type))
</script>

<template>
    <!-- '66' ≈ 40% 不透明度描边，'1a' ≈ 10% 不透明度底色；无颜色时退回 Element 的灰色 -->
    <span v-if="info" class="topic-tag"
          :style="{
              color: info.color || '#909399',
              borderColor: (info.color || '#909399') + '66',
              background: (info.color || '#909399') + '1a'
          }">
        {{ info.name }}
    </span>
</template>

<style scoped>
.topic-tag {
    display: inline-block;
    flex: none;
    height: 20px;
    /* 比 height 少 2px，抵掉上下各 1px 边框，让文字垂直居中 */
    line-height: 18px;
    padding: 0 6px;
    border: 1px solid;
    border-radius: 4px;
    font-size: 12px;
}
</style>
