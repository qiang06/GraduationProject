<!--
  分类标签：帖子列表/详情里显示「失物招领」「经验分享」这类彩色小标签。
  颜色不写死，取自分类自身配置（db_topic_type.color），
  通过与白色混合出的两种透明度做「浅底 + 半透明描边」，所以任何色值都好看。

  架构位置：纯展示组件，自己不请求接口。分类元数据统一放在 Pinia 的 forum.types
  （IndexView 启动时拉一次 /api/forum/types 填充），这里只用 id 反查分类对象，
  所以一页几十个标签不会各自打一次网络请求。
  已知边界：store 里第一个是 id=0 的「全部」伪分类（渐变 color、name 为「全部」），
  本组件不做特判，调用方必须只传真实分类 id，否则列表卡片上会冒出一个「全部」标签。
-->
<script setup>
import {computed} from 'vue'
import {useStore} from '@/store'

/** 入参：只收分类 id，名称与颜色一律由 store 反查，父组件不必重复传 */
const props = defineProps({
    /** db_topic_type.id；传错或分类已删时标签整体不渲染 */
    type: Number
})

/** Pinia 实例：只读 forum.types，本组件不触发分类加载 */
const store = useStore()
// 分类信息来自 store.forum.types（应用启动时拉一次），找不到返回 null
const info = computed(() => store.findTypeById(props.type))
</script>

<template>
    <!-- '66' ≈ 40% 不透明度描边，'1a' ≈ 10% 不透明度底色；无颜色时退回 Element 的灰色 -->
    <!--
      三个色值都由 info.color 派生：直接拼在十六进制颜色末尾就等于「与白纸混色」，
      省掉 rgba 换算，且任何色值都成立；分类没配颜色（或配错）时退回 #909399，
      保证标签不会变成透明看不见。v-if="info" 也不能省：
      分类被后台删掉或调用方传错 id 时 store 反查为 null，不能渲染出一个空标签占位。
    -->
    <span v-if="info" class="topic-tag"
          :style="{
              color: info.color || '#909399',
              borderColor: (info.color || '#909399') + '66',
              background: (info.color || '#909399') + '1a'
          }">
        <!-- 名称取分类表里的 name，不在前端维护映射：后台改分类名后所有标签自动跟着变 -->
        {{ info.name }}
    </span>
</template>

<style scoped>
/* 标签本体：inline-block 让它能贴在同一行的文字后面；flex:none 防止在 flex 行里被压扁导致文字换行 */
.topic-tag {
    display: inline-block;
    flex: none;
    height: 20px;
    /* 比 height 少 2px，抵掉上下各 1px 边框，让文字垂直居中 */
    line-height: 18px;
    padding: 0 6px;
    /* 只写宽度与线型，颜色交给上面的行内 style（描边色、底色都来自分类配置） */
    border: 1px solid;
    border-radius: 4px;
    /* 12px 比正文小一档，和卡片里的辅助信息同字号，避免标签抢标题的视觉重量 */
    font-size: 12px;
}
</style>
