<template>
  <div>
    <div class="today-grid">
      <div class="today-item">
        <div class="today-label">今日销售额</div>
        <div class="today-value">¥ {{ money(today.salesAmount) }}</div>
        <div class="today-sub">{{ today.salesDocCount || 0 }} 张出库单</div>
      </div>
      <div class="today-item">
        <div class="today-label">今日毛利</div>
        <div class="today-value" :class="Number(today.grossProfit) < 0 ? 'warn-text' : ''">
          ¥ {{ money(today.grossProfit) }}
        </div>
        <div class="today-sub">毛利率 {{ today.grossRate ?? 0 }}%</div>
      </div>
      <div class="today-item">
        <div class="today-label">今日入库</div>
        <div class="today-value">¥ {{ money(today.purchaseAmount) }}</div>
        <div class="today-sub">{{ today.purchaseDocCount || 0 }} 张入库单</div>
      </div>
    </div>

    <h4 class="today-h">逾期应收金额最大的三笔</h4>
    <el-table :data="overdueTop" border size="small" empty-text="没有逾期应收，账期都还在">
      <el-table-column prop="partnerName" label="往来单位" min-width="180" show-overflow-tooltip />
      <el-table-column prop="docNo" label="单号" width="170" show-overflow-tooltip />
      <el-table-column prop="dueDate" label="到期日" width="120" />
      <el-table-column label="逾期天数" width="110" align="right">
        <template #default="{ row }">
          <span class="warn-text">{{ row.overdueDays }} 天</span>
        </template>
      </el-table-column>
      <el-table-column label="未结余额" width="150" align="right">
        <template #default="{ row }">{{ money(row.balance) }}</template>
      </el-table-column>
    </el-table>

    <h4 class="today-h">30 天内到期批次</h4>
    <el-table :data="expiringTop" border size="small" empty-text="没有临期批次">
      <el-table-column prop="materialName" label="物料" min-width="180" show-overflow-tooltip />
      <el-table-column prop="batchNo" label="批次" width="160" show-overflow-tooltip />
      <el-table-column prop="expiryDate" label="到期日" width="120" />
      <el-table-column label="剩余天数" width="110" align="right">
        <template #default="{ row }">
          <span :class="Number(row.shelfDays) <= 7 ? 'warn-text' : ''">{{ row.shelfDays }} 天</span>
        </template>
      </el-table-column>
      <el-table-column prop="qty" label="数量" width="110" align="right" />
    </el-table>
  </div>
</template>

<script setup>
defineProps({
  today: { type: Object, default: () => ({}) },
  overdueTop: { type: Array, default: () => [] },
  expiringTop: { type: Array, default: () => [] }
})

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
</script>

<style scoped>
.warn-text {
  color: var(--lite-warning);
  font-weight: 600;
}
.today-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.today-item {
  padding: 14px 16px;
  background: var(--lite-surface-2);
  border: 1px solid var(--lite-border);
  border-radius: 8px;
}
.today-label {
  color: var(--lite-text-secondary);
  font-size: 13px;
}
.today-value {
  font-size: 22px;
  font-weight: 600;
  margin: 6px 0 2px;
  color: var(--lite-text);
}
.today-sub {
  color: var(--lite-text-muted);
  font-size: 12px;
}
.today-h {
  margin: 18px 0 8px;
  font-size: 14px;
  font-weight: 600;
}
</style>