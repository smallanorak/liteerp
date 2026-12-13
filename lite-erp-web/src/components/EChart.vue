<template>
  <div ref="host" class="echart" :style="{ height: height + 'px' }"></div>
</template>

<script setup>
import { onMounted, onBeforeUnmount, onActivated, watch, ref, nextTick } from 'vue'
import * as echarts from 'echarts/core'
import { LineChart, BarChart } from 'echarts/charts'
import {
  GridComponent, TooltipComponent, LegendComponent, DataZoomComponent, MarkLineComponent
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

// 按需注册：只引折线、柱状与坐标轴/提示/图例，打包比全量 echarts 少一半以上
echarts.use([
  LineChart, BarChart,
  GridComponent, TooltipComponent, LegendComponent, DataZoomComponent, MarkLineComponent,
  CanvasRenderer
])

const props = defineProps({
  option: { type: Object, required: true },
  height: { type: Number, default: 280 }
})

const host = ref(null)
let chart = null
let observer = null
let themeObserver = null

/** 跟随应用主题：暗色下用 ECharts 内置 dark 主题，否则坐标轴文字在深底上看不清 */
function echartsTheme() {
  return document.documentElement.dataset.theme === 'dark' ? 'dark' : undefined
}

function render() {
  if (!chart || !props.option) return
  // 背景交给页面控制，避免 dark 主题自带深色底与卡片底色打架
  chart.setOption({ backgroundColor: 'transparent', ...props.option }, true)
}

function resize() {
  if (!chart) return
  // 容器还没露出真实宽度时先不算，等 ResizeObserver 下一次回调，
  // 否则会把图按 0 宽画成一条竖线
  if (!host.value || host.value.clientWidth === 0) return
  chart.resize()
}

/** 主题切换要重建实例：ECharts 的主题只能在 init 时指定 */
function rebuild() {
  if (!host.value) return
  if (chart) {
    chart.dispose()
    chart = null
  }
  chart = echarts.init(host.value, echartsTheme())
  render()
  resize()
}

onMounted(() => {
  chart = echarts.init(host.value, echartsTheme())
  render()
  window.addEventListener('resize', resize)
  // 图表常在 el-tab-pane 里：初始化时该 tab 还是 display:none，宽度为 0。
  // 切到该 tab 时容器宽度才从 0 变成真实值，靠 window.resize 收不到。
  if (typeof ResizeObserver !== 'undefined') {
    observer = new ResizeObserver(() => resize())
    observer.observe(host.value)
  }
  // 深浅色切换后按新主题重画
  themeObserver = new MutationObserver((records) => {
    if (records.some((r) => r.attributeName === 'data-theme')) rebuild()
  })
  themeObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] })
  // 首帧若已经在可见容器里，补一次，防止 init 时拿到的是过渡期的 0 宽
  nextTick(resize)
})

// 报表页在 keep-alive 里，切走再回来容器尺寸才确定，需要补一次 resize
onActivated(() => nextTick(resize))

onBeforeUnmount(() => {
  window.removeEventListener('resize', resize)
  if (observer) observer.disconnect()
  observer = null
  if (themeObserver) themeObserver.disconnect()
  themeObserver = null
  if (chart) chart.dispose()
  chart = null
})

watch(() => props.option, render, { deep: true })
</script>

<style scoped>
.echart {
  width: 100%;
}
</style>