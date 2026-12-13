<template>
  <div>
    <el-radio-group
      :model-value="groupBy"
      size="small"
      style="margin-bottom: 10px"
      @update:model-value="onChange"
    >
      <el-radio-button label="customer">按客户</el-radio-button>
      <el-radio-button label="material">按物料</el-radio-button>
    </el-radio-group>
    <EChart v-if="topRows.length" :option="chartOption" :height="Math.max(160, topRows.length * 34)" />
    <div v-if="!rows.length" class="muted" style="margin-bottom: 8px">所选期间没有出库单</div>
    <el-table :data="rows" border size="small" max-height="380">
      <el-table-column v-if="groupBy === 'material'" prop="code" label="编码" width="120" />
      <el-table-column prop="name" label="对象" min-width="180" show-overflow-tooltip />
      <el-table-column v-if="groupBy === 'material'" prop="qty" label="数量" width="100" align="right" />
      <el-table-column prop="salesAmount" label="销售额" width="140" align="right">
        <template #default="{ row }">{{ money(row.salesAmount) }}</template>
      </el-table-column>
      <el-table-column prop="costAmount" label="成本" width="140" align="right">
        <template #default="{ row }">{{ money(row.costAmount) }}</template>
      </el-table-column>
      <el-table-column prop="grossProfit" label="毛利" width="140" align="right">
        <template #default="{ row }">{{ money(row.grossProfit) }}</template>
      </el-table-column>
      <el-table-column label="毛利率" width="110" align="right">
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
  rows: { type: Array, default: () => [] },
  groupBy: { type: String, default: 'customer' }
})
const emit = defineEmits(['update:groupBy', 'change'])

/** 只画前 10：排行图看的是"谁贡献最大"，全量条数会把图压成一根线 */
const topRows = computed(() =>
  [...(props.rows || [])]
    .sort((a, b) => Number(b.grossProfit) - Number(a.grossProfit))
    .slice(0, 10)
    .reverse()
)

const colors = useChartColors()

const chartOption = computed(() => ({
  grid: { left: 8, right: 84, top: 8, bottom: 8, containLabel: true },
  tooltip: {
    trigger: 'axis',
    axisPointer: { type: 'shadow' },
    formatter: (items) => {
      const it = items[0]
      const row = topRows.value[it.dataIndex] || {}
      return [
        row.name,
        `销售额：¥ ${money(row.salesAmount)}`,
        `毛利：¥ ${money(row.grossProfit)}（${row.grossRate}%）`
      ].join('<br/>')
    }
  },
  xAxis: {
    type: 'value',
    axisLabel: { color: colors.value.labelText },
    splitLine: { lineStyle: { color: colors.value.splitLine } }
  },
  yAxis: {
    type: 'category',
    data: topRows.value.map((r) => r.name),
    axisTick: { show: false },
    axisLine: { lineStyle: { color: colors.value.axisLine } },
    axisLabel: { color: colors.value.axisText, width: 120, overflow: 'truncate' }
  },
  series: [{
    name: '毛利',
    type: 'bar',
    barMaxWidth: 16,
    itemStyle: {
      borderRadius: [0, 3, 3, 0],
      // 负毛利单独标红，避免"排行第一"其实是亏损
      color: (p) => (Number(p.value) < 0 ? colors.value.danger : colors.value.primary)
    },
    label: {
      show: true,
      position: 'right',
      color: colors.value.labelText,
      formatter: (p) => money(p.value)
    },
    data: topRows.value.map((r) => Number(r.grossProfit) || 0)
  }]
}))

function onChange(value) {
  emit('update:groupBy', value)
  emit('change', value)
}

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
</script>

<style scoped>
.warn-text {
  color: var(--lite-warning);
  font-weight: 600;
}
</style>