<template>
  <div>
    <el-alert type="info" :closable="false" show-icon
      title="按入库流水先进先出摊销：出库先吃最早的批次，剩下的按入库日分档；金额按当前平均成本计价，四档合计 = 库存金额" />
    <el-row :gutter="12" style="margin-top: 12px">
      <el-col :span="6" v-for="b in buckets" :key="b.label">
        <div class="kpi" :class="tone(b.label)">
          <div class="kpi-label">{{ b.label }}</div>
          <div class="kpi-value">¥ {{ money(b.amount) }}</div>
          <div class="kpi-sub">占比 {{ b.ratio }}% · 数量 {{ b.qty }}</div>
        </div>
      </el-col>
    </el-row>
    <div v-if="Number(aging.unmatchedQty) > 0" class="aging-note">
      另有 {{ aging.unmatchedQty }} 件库存没有入库流水（历史期初直接建账），已按最老一档计入「90天以上」，请核对期初。
    </div>
    <el-table :data="aging.rows || []" border size="small" max-height="360" style="margin-top: 12px">
      <el-table-column prop="warehouseName" label="仓库" width="130" show-overflow-tooltip />
      <el-table-column prop="materialCode" label="编码" width="120" />
      <el-table-column prop="materialName" label="物料" min-width="170" show-overflow-tooltip />
      <el-table-column label="库龄档" width="110">
        <template #default="{ row }">
          <el-tag :type="row.bucket === '90天以上' ? 'danger' : row.bucket === '61-90天' ? 'warning' : 'info'"
            size="small">{{ row.bucket }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="qty" label="数量" width="110" align="right" />
      <el-table-column label="金额" width="140" align="right">
        <template #default="{ row }">{{ money(row.amount) }}</template>
      </el-table-column>
      <el-table-column label="账龄" width="100" align="right">
        <template #default="{ row }">{{ row.ageDays == null ? '无流水' : row.ageDays + ' 天' }}</template>
      </el-table-column>
    </el-table>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  /** { buckets, rows, unmatchedQty } */
  aging: { type: Object, default: () => ({ buckets: [], rows: [], unmatchedQty: 0 }) }
})

const buckets = computed(() => props.aging.buckets || [])

function tone(label) {
  if (label === '90天以上') return 'red'
  if (label === '61-90天') return 'orange'
  return 'blue'
}

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
</script>

<style scoped>
.kpi {
  background: var(--lite-surface);
  border-radius: 10px;
  padding: 16px 18px;
  border: 1px solid var(--lite-border);
  border-left: 4px solid var(--lite-primary);
  box-shadow: var(--lite-shadow-sm);
}
.kpi.red {
  border-left-color: var(--lite-danger);
}
.kpi.orange {
  border-left-color: var(--lite-warning);
}
.kpi.blue {
  border-left-color: var(--lite-primary);
}
.kpi-label {
  color: var(--lite-text-secondary);
  font-size: 13px;
}
.kpi-value {
  font-size: 24px;
  font-weight: 600;
  margin: 6px 0 4px;
  color: var(--lite-text);
}
.kpi-sub {
  color: var(--lite-text-muted);
  font-size: 12px;
}
.aging-note {
  margin-top: 10px;
  padding: 8px 12px;
  background: var(--lite-danger-soft);
  border-left: 3px solid var(--lite-danger);
  color: var(--lite-danger);
  font-size: 13px;
}
</style>