<!--
  天气小组件（首页右栏）。
  纯展示：数据由父组件（IndexView）拉取后通过 data 传入，失败时显示重试按钮并回抛 retry 事件。
  图标用和风天气的字体图标 qi-<icon>-fill，需要 index.html 里引入的 qweather-icons.css。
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

const emit = defineEmits(['retry'])
</script>

<template>
    <!-- 固定高度防止加载前后页面跳动 -->
    <div style="height: 160px" v-loading="!data.success && !failed"
         element-loading-text="正在加载天气信息...">
        <div v-if="failed" class="weather-failed">
            <el-icon>
                <Warning/>
            </el-icon>
            <div class="weather-failed-text">{{ data.error || '天气信息加载失败' }}</div>
            <el-button size="small" @click="emit('retry')">重试</el-button>
        </div>
        <template v-else-if="data.success">
            <!-- 上半部分：左图标、中温度、右城市 -->
            <div style="display: flex;justify-content: space-between;margin: 10px 20px">
                <div style="font-size: 45px;color: grey">
                    <i :class="`qi-${data.now.icon}-fill`"></i>
                </div>
                <div style="font-weight: bold;text-align: center">
                    <div style="font-size: 25px">{{data.now.temp}}℃</div>
                    <div style="font-size: 15px">{{data.now.text}}</div>
                </div>
                <div style="margin-top: 13px">
                    <div style="font-size: 15px">{{`${data.location.country} ${data.location.adm1}`}}</div>
                    <div style="font-size: 14px;color: grey">{{`${data.location.adm2} ${data.location.name}区`}}</div>
                </div>
            </div>
            <el-divider style="margin: 10px 0"/>
            <!-- 下半部分：未来 5 个整点的预报（hourly 由后端截取） -->
            <div style="display: grid;grid-template-columns: repeat(5, 1fr);text-align: center">
                <div v-for="item in data.hourly">
                    <!-- fxTime 是 ISO 时间串，这里只取小时数展示 -->
                    <div style="font-size: 13px">{{new Date(item.fxTime).getHours()}} 时</div>
                    <div style="font-size: 23px">
                        <i :class="`qi-${item.icon}-fill`"></i>
                    </div>
                    <div style="font-size: 12px">{{item.temp}}℃</div>
                </div>
            </div>
        </template>
    </div>
</template>

<style scoped>
/* 失败态：竖向居中排列图标、提示文案与重试按钮 */
.weather-failed {
    height: 140px;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 8px;
    color: var(--el-text-color-secondary);
}

.weather-failed .el-icon {
    font-size: 24px;
    color: var(--el-color-warning);
}

.weather-failed-text {
    font-size: 13px;
}
</style>
