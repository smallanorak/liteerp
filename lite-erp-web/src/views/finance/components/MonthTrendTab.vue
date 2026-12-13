<template>
  <div>
    <div class="chart-head">
      <span class="muted">近 6 个月，退货按退货日期扣回当月；柱为金额，线为毛利率</span>
    </div>
    <EChart :option="option" :height="280" />
    <el-table :data="rows" border size="small" style="margin-top: 12px">
      <el-table-column prop="month" label="月份" width="140" />
      <el-table-column label="销售额" min-width="160" align="right">
        <template #default="{ row }">{{ money(row.salesAmount) }}</template>
      </el-table-column>
      <el-table-column label="成本" min-width="160" align="right">
        <template #default="{ row }">{{ money(row.salesCost) }}</template>
      </el-table-column>
      <el-table-column label="毛利" min-width="160" align="right">
        <template #default="{ row }">{{ money(row.grossProfit) }}</template>
      </el-table-column>
      <el-table-column label="毛利率" min-width="140" align="right">
        <template #default="{ row }">
          <span :class="Number(row.grossRate) < 10 ? 'warn-text' : ''">{{ row.grossRate }}%</span>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import EChart from '../../../components/EChart.vue'
import { useChartColors } from '../../../utils/chartColors'

const props = defineProps({
  rows: { type: Array, default: () => [] }
})

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

const colors = useChartColors()

const option = computed(() => {
  const rows = props.rows || []
  return {
    // 右侧留出百分比轴的宽度，同时避开右下角的智能客服悬浮球，别把刻度压住
    grid: { left: 64, right: 92, top: 36, bottom: 32 },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (items) => {
        const title = items[0]?.axisValue || ''
        const lines = items.map((it) => {
          const value = it.seriesName === '毛利率'
            ? `${it.value}%`
            : `¥ ${money(it.value)}`
          return `${it.marker}${it.seriesName}：${value}`
        })
        return [title, ...lines].join('<br/>')
      }
    },
    legend: { top: 0, itemWidth: 12, itemHeight: 8 },
    xAxis: {
      type: 'category',
      data: rows.map((r) => r.month),
      axisTick: { show: false },
      axisLine: { lineStyle: { color: colors.value.axisLine } },
      axisLabel: { color: colors.value.axisText }
    },
    yAxis: [
      {
        type: 'value',
        axisLabel: { color: colors.value.axisText },
        splitLine: { lineStyle: { color: colors.value.splitLine } }
      },
      {
        type: 'value',
        axisLabel: { formatter: '{value}%', color: colors.value.warning },
        splitLine: { show: false }
      }
    ],
    series: [
      {
        name: '销售额',
        type: 'bar',
        barMaxWidth: 26,
        itemStyle: { color: colors.value.primary, borderRadius: [3, 3, 0, 0] },
        data: rows.map((r) => Number(r.salesAmount) || 0)
      },
      {
        name: '毛利',
        type: 'bar',
        barMaxWidth: 26,
        itemStyle: { color: colors.value.success, borderRadius: [3, 3, 0, 0] },
        data: rows.map((r) => Number(r.grossProfit) || 0)
      },
      {
        name: '毛利率',
        type: 'line',
        yAxisIndex: 1,
        smooth: true,
        symbolSize: 6,
        itemStyle: { color: colors.value.warning },
        lineStyle: { width: 2 },
        data: rows.map((r) => Number(r.grossRate) || 0)
      }
    ]
  }
})
</script>

<style scoped>
.warn-text {
  color: var(--lite-warning);
  font-weight: 600;
}
.chart-head {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 6px;
  font-size: 13px;
}
</style>