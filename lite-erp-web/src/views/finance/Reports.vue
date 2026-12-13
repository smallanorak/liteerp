<template>
  <div class="page">
    <div class="page-toolbar">
      <el-date-picker v-model="range" type="daterange" value-format="YYYY-MM-DD"
        start-placeholder="开始日期" end-placeholder="结束日期" style="width: 260px" @change="loadAll" />
      <el-button @click="loadAll">刷新</el-button>
      <el-button v-if="can('rpt:view')" type="primary" plain @click="exportCurrent">
        <el-icon><Download /></el-icon>导出当前表
      </el-button>
      <div class="spacer"></div>
      <span class="muted">口径：销售额取已确认出库；毛利 = 销售额 - 出库成本；库存金额 = 数量 × 平均成本</span>
    </div>

    <el-alert v-if="overview.scopeNote" class="scope-bar" type="info" :closable="false" show-icon
      :title="scopeTitle" :description="overview.scopeNote" />

    <el-row :gutter="12">
      <el-col :span="6" v-for="card in cards" :key="card.label">
        <div class="kpi" :class="card.tone">
          <div class="kpi-label"><i class="kpi-dot"></i>{{ card.label }}</div>
          <div class="kpi-value">{{ card.value }}</div>
          <div class="kpi-sub">{{ card.sub }}</div>
        </div>
      </el-col>
    </el-row>

    <div class="card" style="margin-top: 16px">
      <el-tabs v-model="tab">
        <el-tab-pane lazy label="今日" name="today">
          <TodayTab :today="today" :overdue-top="overdueTop" :expiring-top="expiringTop" />
        </el-tab-pane>

        <el-tab-pane lazy label="毛利排行" name="gross">
          <GrossTab v-model:group-by="groupBy" :rows="grossRows" @change="loadGross" />
        </el-tab-pane>

        <el-tab-pane lazy label="库存周转" name="turnover">
          <el-alert type="info" :closable="false" show-icon
            :title="overview.metricScopeNotes?.turnover || '库存周转口径'"
            description="周转天数 = 库存金额 ÷ 日均出库成本（期初+期末/2 的简化口径）；「零出库」说明这批货压着没动" />
          <el-table :data="turnoverRows" border size="small" max-height="380" style="margin-top: 10px">
            <el-table-column prop="code" label="编码" width="120" />
            <el-table-column prop="name" label="物料" min-width="170" show-overflow-tooltip />
            <el-table-column prop="stockAmount" label="库存金额" width="140" align="right">
              <template #default="{ row }">{{ money(row.stockAmount) }}</template>
            </el-table-column>
            <el-table-column prop="outCost" label="期间出库成本" width="150" align="right">
              <template #default="{ row }">{{ money(row.outCost) }}</template>
            </el-table-column>
            <el-table-column label="周转天数" width="120" align="right">
              <template #default="{ row }">
                <el-tag v-if="row.idle" type="danger" size="small">零出库</el-tag>
                <span v-else>{{ row.turnoverDays ?? '-' }}</span>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane lazy label="采购价格趋势" name="price">
          <el-table :data="priceRows" border size="small" max-height="380">
            <el-table-column prop="code" label="编码" width="120" />
            <el-table-column prop="name" label="物料" min-width="160" show-overflow-tooltip />
            <el-table-column prop="bizMonth" label="月份" width="110" />
            <el-table-column prop="qty" label="数量" width="100" align="right" />
            <el-table-column prop="avgPrice" label="均价" width="110" align="right">
              <template #default="{ row }">{{ money(row.avgPrice) }}</template>
            </el-table-column>
            <el-table-column prop="minPrice" label="最低" width="110" align="right">
              <template #default="{ row }">{{ money(row.minPrice) }}</template>
            </el-table-column>
            <el-table-column prop="maxPrice" label="最高" width="110" align="right">
              <template #default="{ row }">{{ money(row.maxPrice) }}</template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane lazy label="月度趋势" name="month">
          <MonthTrendTab :rows="trendRows" />
        </el-tab-pane>

        <el-tab-pane lazy label="库龄分析" name="aging">
          <el-alert type="info" :closable="false" show-icon
            :title="overview.metricScopeNotes?.aging || '库龄按剩余批次入库时间计算'" />
          <AgingTab :aging="aging" />
        </el-tab-pane>

        <el-tab-pane lazy label="按日毛利" name="trend">
          <EChart v-if="dailyRows.length" :option="dailyOption" :height="260" />
          <div v-else class="muted" style="padding: 20px 0">所选期间没有出库单</div>
          <el-table :data="overview.dailyTrend || []" border size="small" max-height="380">
            <el-table-column prop="bizDate" label="日期" width="160" />
            <el-table-column prop="amount" label="销售额" min-width="170" align="right">
              <template #default="{ row }">{{ money(row.amount) }}</template>
            </el-table-column>
            <el-table-column prop="gross" label="毛利" min-width="170" align="right">
              <template #default="{ row }">{{ money(row.gross) }}</template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { reportApi, exportApi, financeApi, inventoryApi } from '../../api'
import { useUserStore } from '../../stores/user'
import TodayTab from './components/TodayTab.vue'
import GrossTab from './components/GrossTab.vue'
import MonthTrendTab from './components/MonthTrendTab.vue'
import AgingTab from './components/AgingTab.vue'
import EChart from '../../components/EChart.vue'

const userStore = useUserStore()
const can = (code) => userStore.can(code)

const range = ref(defaultRange())
/** 默认落在「今日」：打开报表第一眼要知道今天卖了多少、谁欠钱没还 */
const tab = ref('today')
const today = ref({})
const overdueTop = ref([])
const expiringTop = ref([])
const groupBy = ref('customer')
const overview = ref({})
const grossRows = ref([])
const turnoverRows = ref([])
const priceRows = ref([])
const trendRows = ref([])
const aging = ref({ buckets: [], rows: [], unmatchedQty: 0 })

function defaultRange() {
  const end = new Date()
  const start = new Date()
  start.setDate(1)
  return [iso(start), iso(end)]
}
function iso(d) {
  return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10)
}
function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

const params = () => ({ startDate: range.value?.[0], endDate: range.value?.[1] })

/** 后端按 sys_role.data_scope 过滤单据类指标，这里把口径摆在最上面，避免主管拿部门数当公司数 */
const scopeTitle = computed(() => ({
  ALL: '数据范围：全公司',
  DEPT: '数据范围：本部门',
  SELF: '数据范围：仅本人'
}[overview.value.dataScope] || '数据范围：未知'))

const dailyRows = computed(() => overview.value.dailyTrend || [])

const dailyOption = computed(() => {
  const rows = dailyRows.value
  return {
    grid: { left: 64, right: 24, top: 36, bottom: 32 },
    tooltip: {
      trigger: 'axis',
      formatter: (items) => {
        const title = items[0]?.axisValue || ''
        return [title, ...items.map((it) => `${it.marker}${it.seriesName}：¥ ${money(it.value)}`)].join('<br/>')
      }
    },
    legend: { top: 0, itemWidth: 12, itemHeight: 8 },
    xAxis: {
      type: 'category',
      data: rows.map((r) => String(r.bizDate || '').slice(5)),
      axisTick: { show: false },
      axisLabel: { color: '#6b7280' }
    },
    yAxis: { type: 'value', axisLabel: { color: '#6b7280' }, splitLine: { lineStyle: { color: '#f1f3f6' } } },
    series: [
      {
        name: '销售额',
        type: 'bar',
        barMaxWidth: 22,
        itemStyle: { color: '#409eff', borderRadius: [3, 3, 0, 0] },
        data: rows.map((r) => Number(r.amount) || 0)
      },
      {
        name: '毛利',
        type: 'line',
        smooth: true,
        symbolSize: 5,
        itemStyle: { color: '#67c23a' },
        data: rows.map((r) => Number(r.gross) || 0)
      }
    ]
  }
})

const cards = computed(() => {
  const o = overview.value
  return [
    {
      label: '销售额', tone: 'blue',
      value: `¥ ${money(o.salesAmount)}`,
      sub: `${o.salesDocCount || 0} 张出库单 · 退货 ${money(o.returnAmount)}`
    },
    {
      label: '毛利', tone: Number(o.grossProfit) >= 0 ? 'green' : 'red',
      value: `¥ ${money(o.grossProfit)}`,
      sub: `毛利率 ${o.grossRate ?? 0}% · 成本 ${money(o.salesCost)}`
    },
    {
      label: '应收 / 逾期', tone: Number(o.overdueReceivable) > 0 ? 'orange' : 'blue',
      value: `¥ ${money(o.receivable)}`,
      sub: `逾期 ${money(o.overdueReceivable)} · 应付 ${money(o.payable)}`
    },
    {
      label: '库存金额', tone: 'purple',
      value: `¥ ${money(o.stockAmount)}`,
      sub: `采购 ${money(o.purchaseAmount)} · ${o.purchaseDocCount || 0} 单`
    }
  ]
})

async function loadOverview() {
  overview.value = (await reportApi.overview(params())) || {}
}
async function loadGross() {
  grossRows.value = (await reportApi.grossProfit({ ...params(), groupBy: groupBy.value })) || []
}
async function loadTurnover() {
  turnoverRows.value = (await reportApi.turnover(params())) || []
}
async function loadPrice() {
  priceRows.value = (await reportApi.priceTrend(params())) || []
}
async function loadTrend() {
  trendRows.value = (await reportApi.monthlyTrend(6)) || []
}
async function loadAging() {
  aging.value = (await reportApi.inventoryAging()) || { buckets: [], rows: [], unmatchedQty: 0 }
}
async function loadToday() {
  const day = iso(new Date())
  const [o, arap, batches] = await Promise.all([
    reportApi.overview({ startDate: day, endDate: day }),
    financeApi.arap({ type: 'AR', status: 'OPEN', page: 1, size: 100 }),
    inventoryApi.expiring(30)
  ])
  today.value = o || {}
  const now = new Date()
  const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime()
  overdueTop.value = (arap?.records || [])
    .filter((r) => r.dueDate && Number(r.balance) > 0)
    .map((r) => ({
      ...r,
      overdueDays: Math.floor((startOfToday - new Date(`${r.dueDate}T00:00:00`).getTime()) / 86400000)
    }))
    .filter((r) => r.overdueDays > 0)
    .sort((a, b) => Number(b.balance) - Number(a.balance))
    .slice(0, 3)
  expiringTop.value = (batches || []).slice(0, 3)
}

async function loadAll() {
  await Promise.all([loadToday(), loadOverview(), loadGross(), loadTurnover(), loadPrice(), loadTrend(), loadAging()])
}

/** 导出跟着当前 tab 走：看的是哪张表，导出的就是哪张，不用再选一次 */
async function exportCurrent() {
  const p = params()
  if (tab.value === 'gross') {
    await exportApi.grossProfit({ ...p, groupBy: groupBy.value })
  } else if (tab.value === 'today') {
    const day = iso(new Date())
    await exportApi.overview({ startDate: day, endDate: day })
  } else if (tab.value === 'turnover') {
    await exportApi.turnover(p)
  } else if (tab.value === 'price') {
    await exportApi.priceTrend(p)
  } else {
    await exportApi.overview(p)
  }
  ElMessage.success('已开始下载')
}

onMounted(loadAll)
</script>

<style scoped>
/* 卡片本身保持中性，语义只落在标签前的一个小圆点上；四张卡并排时不再像四根彩条 */
.kpi {
  background: var(--lite-surface);
  border-radius: 10px;
  padding: 16px 18px;
  border: 1px solid var(--lite-border);
  box-shadow: var(--lite-shadow-sm);
  transition: box-shadow 0.15s, transform 0.15s;
}
.kpi:hover {
  box-shadow: var(--lite-shadow);
  transform: translateY(-1px);
}
.kpi-dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  margin-right: 6px;
  vertical-align: 1px;
  background: var(--lite-primary);
}
.kpi.green .kpi-dot { background: var(--lite-success); }
.kpi.red .kpi-dot { background: var(--lite-danger); }
.kpi.orange .kpi-dot { background: var(--lite-warning); }
.kpi.purple .kpi-dot { background: #8e6cf0; }
.kpi-label {
  color: var(--lite-text-secondary);
  font-size: 13px;
  display: flex;
  align-items: center;
}
.kpi-value {
  font-size: 26px;
  font-weight: 600;
  margin: 8px 0 4px;
  color: var(--lite-text);
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
}
.kpi-sub { color: var(--lite-text-muted); font-size: 12px; }
.scope-bar { margin-bottom: 12px; }
</style>
