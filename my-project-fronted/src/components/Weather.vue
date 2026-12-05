<!--
  天气小组件（首页右栏）。
  纯展示：数据由父组件（IndexView）拉取后通过 data 传入，失败时显示重试按钮并回抛 retry 事件。
  图标用和风天气的字体图标 qi-<icon>-fill，需要 index.html 里引入的 qweather-icons.css。

  架构位置：哑组件（dumb component），自身不含请求、不含定位、不含定时器。
  浏览器定位、城市切换与 localStorage 缓存全在父组件（views/forum/TopicList.vue）里，
  所以这个组件可以被复制到任何页面复用，只喂一个对象就能渲染。
  三态渲染顺序：failed（请求本身失败）→ 失败卡片 + 重试；data.success 为假且未失败 → loading 遮罩；
  success 为真 → 实时天气 + 5 个整点预报。
  坑：failed 是「网络/接口炸了」，success=false 是「接口通了但业务失败」，两者必须分开判断，
  父组件传的是 reactive 对象（初值 location/now 为 {}、hourly 为 []），
  所以模板里读出 data.now.temp 是 undefined 而不是抛错，首屏不会白屏。
-->
<script setup>
import {Warning} from '@element-plus/icons-vue'

defineProps({
    /**
     * 后端 /api/forum/weather 的返回：
     * {success, now:{temp,text,icon}, location:{country,adm1,adm2,name}, hourly:[{fxTime,icon,temp}]}
     * 失败时是 {success:false, error:'...'}
     */
    data: Object,
    /** 请求本身失败（网络/接口异常）与 data.success=false 是两回事，这里分开判断 */
    failed: Boolean
})

/** 唯一向外事件：retry，通知父组件重新定位并重新请求一次天气 */
const emit = defineEmits(['retry'])
</script>

<template>
    <!-- 固定高度防止加载前后页面跳动 -->
    <div style="height: 160px" v-loading="!data.success && !failed"
         element-loading-text="正在加载天气信息...">
        <!-- 第一态：请求本身失败。放在 v-if 首位，保证 error 文案与重试按钮优先于其它两态 -->
        <div v-if="failed" class="weather-failed">
            <el-icon>
                <Warning/>
            </el-icon>
            <!-- 优先用后端/网络层给的具体原因（如「天气请求超时」），没有才退回通用文案 -->
            <div class="weather-failed-text">{{ data.error || '天气信息加载失败' }}</div>
            <!-- 点击只抛事件，真正的重新定位+请求由父组件的 retryWeather 做，本组件不碰网络 -->
            <el-button size="small" @click="emit('retry')">重试</el-button>
        </div>
        <template v-else-if="data.success">
            <!-- 上半部分：左图标、中温度、右城市 -->
            <div style="display: flex;justify-content: space-between;margin: 10px 20px">
                <!-- 左侧天气图标：class 由后端给的 icon 码拼成和风图标类的名称，字号 45px 当主视觉 -->
                <div style="font-size: 45px;color: grey">
                    <i :class="`qi-${data.now.icon}-fill`"></i>
                </div>
                <!-- 中间：实时温度做主信息（25px 加粗），下面一行是文字描述（晴/多云） -->
                <div style="font-weight: bold;text-align: center">
                    <div style="font-size: 25px">{{data.now.temp}}℃</div>
                    <div style="font-size: 15px">{{data.now.text}}</div>
                </div>
                <!-- 右侧：国家 + 一级行政区一行，二级行政区 + 区县一行，字号更小让位给温度 -->
                <div style="margin-top: 13px">
                    <div style="font-size: 15px">{{`${data.location.country} ${data.location.adm1}`}}</div>
                    <div style="font-size: 14px;color: grey">{{`${data.location.adm2} ${data.location.name}区`}}</div>
                </div>
            </div>
            <el-divider style="margin: 10px 0"/>
            <!-- 下半部分：未来 5 个整点的预报（hourly 由后端截取） -->
            <div style="display: grid;grid-template-columns: repeat(5, 1fr);text-align: center">
                <!-- 定长 5 列的网格，列宽均分；hourly 不足 5 条时后面留空，不会把格子挤变形 -->
                <div v-for="item in data.hourly">
                    <!-- fxTime 是 ISO 时间串，这里只取小时数展示 -->
                    <div style="font-size: 13px">{{new Date(item.fxTime).getHours()}} 时</div>
                    <!-- 每个整点的天气图标，字号比主图标小一档 -->
                    <div style="font-size: 23px">
                        <i :class="`qi-${item.icon}-fill`"></i>
                    </div>
                    <!-- 该整点的气温，12px 是最弱的视觉层级 -->
                    <div style="font-size: 12px">{{item.temp}}℃</div>
                </div>
            </div>
        </template>
    </div>
</template>

<style scoped>
/* 失败态：竖向居中排列图标、提示文案与重试按钮 */
.weather-failed {
    /* 高度写死 140px：与加载中/正常态卡片大致同高，取失败天气时卡片不塌陷、下方内容不上跳 */
    height: 140px;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    /* 8px 是图标、文案、重试按钮之间的统一间距；文字取次要色而不是红色，拉取失败不等于系统报错 */
    gap: 8px;
    color: var(--el-text-color-secondary);
}

/* 警告图标稍大并用主题的 warning 黄：失败不是错误，不用红色，避免整块卡片看起来像报错 */
.weather-failed .el-icon {
    font-size: 24px;
    color: var(--el-color-warning);
}

/* 失败原因文案：13px 与卡片内辅助文字一致，长文案由父级宽度自然换行 */
.weather-failed-text {
    font-size: 13px;
}
</style>
