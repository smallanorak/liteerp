import { computed } from 'vue'
import { isDarkNow } from '../composables/useAppearance'

/**
 * ECharts 的坐标轴、网格、文字色没法用 CSS 变量，写在组件里又会和主题打架。
 * 这里按当前主题给一套，和 theme.css 的令牌保持一致；主题切换时 computed 会重算。
 */
export function useChartColors() {
  return computed(() => {
    const dark = isDarkNow.value
    return {
      // 坐标轴文字：浅色下用次级灰，深色下必须提亮，否则贴着深底看不见
      axisText: dark ? '#94a3b8' : '#4b5563',
      // 次要说明、数值标签
      labelText: dark ? '#94a3b8' : '#6b7280',
      axisLine: dark ? '#243044' : '#e5e7eb',
      splitLine: dark ? '#1f2a3d' : '#f1f3f6',
      primary: dark ? '#3b82f6' : '#2563eb',
      success: dark ? '#4ade80' : '#16a34a',
      warning: dark ? '#fbbf24' : '#d97706',
      danger: dark ? '#f87171' : '#dc2626',
      tooltipBg: dark ? '#182338' : '#ffffff',
      tooltipBorder: dark ? '#243044' : '#e2e8f0',
      tooltipText: dark ? '#e2e8f0' : '#1f2937'
    }
  })
}