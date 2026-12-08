<template>
  <div>
    <div class="m-page-head">
      <div>
        <h1 class="m-page-title">库存</h1>
        <div class="m-page-sub">按仓库、编码或条码查现场余量</div>
      </div>
      <button class="m-btn scan-btn" type="button" @click="$router.push('/m/scan')">
        <el-icon><Camera /></el-icon>
        扫码
      </button>
    </div>

    <div class="stock-filter">
      <el-select v-model="warehouseId" clearable placeholder="全部仓库" size="large" @change="reload">
        <el-option v-for="w in warehouses" :key="w.id" :label="w.name" :value="w.id" />
      </el-select>
    </div>

    <div class="m-search">
      <el-input
        v-model="keyword"
        size="large"
        placeholder="物料编码 / 名称 / 条码"
        clearable
        @keyup.enter="reload"
        @clear="reload"
      />
      <el-button type="primary" size="large" :loading="loading" @click="reload">查询</el-button>
    </div>

    <div class="m-hint">
      默认只显示有库存的物料；输入关键字可查零库存物料。
    </div>

    <div v-if="rows.length" class="stock-list">
      <button v-for="row in rows" :key="row.warehouseId + '-' + row.materialId" class="m-card stock-card" type="button" @click="openDetail(row)">
        <div class="m-card-head">
          <span class="m-name">{{ row.materialName }}</span>
          <span class="m-qty">{{ num(row.qty) }} {{ row.unitName }}</span>
        </div>
        <div class="m-meta">
          <span>{{ row.materialCode }}</span>
          <span>{{ row.warehouseName }}</span>
        </div>
        <div v-if="showCost" class="m-meta">
          <span>均价 {{ money(row.avgCost) }}</span>
          <span>金额 {{ money(row.amount) }}</span>
        </div>
        <div v-if="row.warning" class="stock-warning">低于安全库存</div>
      </button>

      <button v-if="rows.length < total" class="m-btn block more-btn" type="button" :disabled="loadingMore" @click="loadMore">
        {{ loadingMore ? '加载中…' : `加载更多（${rows.length}/${total}）` }}
      </button>
    </div>

    <div v-else-if="!loading" class="m-empty">
      <div>{{ keyword ? '没有查到匹配的库存' : '当前没有库存记录' }}</div>
      <div>换个编码，或扫物料条码试试</div>
    </div>

    <div v-if="detailRow" class="m-sheet-mask" @click="closeDetail"></div>
    <section v-if="detailRow" class="m-detail-sheet" aria-label="库存详情">
      <div class="m-sheet-head">
        <div>
          <h2 class="m-sheet-title">{{ detailRow.materialName }}</h2>
          <div class="m-page-sub">{{ detailRow.materialCode }} · {{ detailRow.warehouseName }}</div>
        </div>
        <el-button circle aria-label="关闭" @click="closeDetail">×</el-button>
      </div>

      <div class="stock-detail-total">
        <span>现存</span>
        <strong>{{ num(detailRow.qty) }} {{ detailRow.unitName }}</strong>
      </div>
      <div v-if="showCost" class="stock-detail-cost">
        均价 {{ money(detailRow.avgCost) }} · 金额 {{ money(detailRow.amount) }}
      </div>

      <div class="m-section">
        <div class="m-section-title">批次余量</div>
        <div v-if="detailLoading" class="m-empty">加载中…</div>
        <div v-else-if="batches.length">
          <div v-for="b in batches" :key="b.batchNo" class="m-card">
            <div class="m-card-head">
              <span class="m-name">批次 {{ b.batchNo }}</span>
              <span class="m-qty small">{{ num(b.qty) }} {{ b.unitName }}</span>
            </div>
            <div class="m-meta">
              <span>{{ b.productionDate ? `生产 ${b.productionDate}` : '未录生产日期' }}</span>
              <span :class="b.shelfDays != null && b.shelfDays < 0 ? 'm-danger' : b.shelfDays != null && b.shelfDays <= 30 ? 'm-warn' : ''">
                {{ b.expiryDate ? `到期 ${b.expiryDate}` : '无到期日' }}
              </span>
            </div>
          </div>
        </div>
        <div v-else class="m-empty">该物料没有批次余量</div>
      </div>

      <div class="m-section">
        <div class="m-section-title">最近流水</div>
        <div v-if="detailLoading" class="m-empty">加载中…</div>
        <div v-else-if="txns.length">
          <div v-for="t in txns" :key="t.id" class="stock-txn">
            <div>
              <strong>{{ bizText(t.bizType) }}</strong>
              <div class="m-page-sub">{{ t.docNo || '—' }} · {{ timeText(t.createdAt) }}</div>
            </div>
            <span :class="Number(t.qty) >= 0 ? 'stock-in' : 'stock-out'">
              {{ Number(t.qty) >= 0 ? '+' : '' }}{{ num(t.qty) }}
            </span>
          </div>
        </div>
        <div v-else class="m-empty">还没有出入库流水</div>
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { Camera } from '@element-plus/icons-vue'
import { batchApi, inventoryApi, warehouseApi } from '../../api'
import { useUserStore } from '../../stores/user'

const route = useRoute()
const userStore = useUserStore()
const can = (code) => userStore.can(code)

const showCost = computed(() => userStore.isAdmin || can('fin:view') || can('rpt:view'))
const warehouses = ref([])
const warehouseId = ref(null)
const keyword = ref(String(route.query.keyword || ''))
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = 20
const loading = ref(false)
const loadingMore = ref(false)

const detailRow = ref(null)
const batches = ref([])
const txns = ref([])
const detailLoading = ref(false)

function num(v) {
  return Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 4 })
}

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

function timeText(v) {
  return v ? String(v).replace('T', ' ').slice(0, 16) : '—'
}

function bizText(type) {
  return {
    PUR_RECEIPT: '采购入库',
    SAL_SHIPMENT: '销售出库',
    INV_ADJUST: '库存调整',
    INV_TRANSFER: '仓库调拨',
    PUR_RETURN: '采购退货',
    SAL_RETURN: '销售退货'
  }[type] || type || '库存变动'
}

async function loadWarehouses() {
  try {
    warehouses.value = (await warehouseApi.list()) || []
  } catch {
    warehouses.value = []
  }
}

async function load(reset = true) {
  if (reset) {
    page.value = 1
    loading.value = true
  } else {
    loadingMore.value = true
  }
  try {
    const params = {
      page: page.value,
      size,
      onlyPositive: !keyword.value.trim(),
      keyword: keyword.value.trim() || undefined,
      warehouseId: warehouseId.value || undefined
    }
    const data = await inventoryApi.stocks(params)
    const records = data?.records || []
    rows.value = reset ? records : rows.value.concat(records)
    total.value = Number(data?.total || 0)
  } finally {
    loading.value = false
    loadingMore.value = false
  }
}

function reload() {
  load(true)
}

function loadMore() {
  page.value += 1
  load(false)
}

async function openDetail(row) {
  detailRow.value = row
  batches.value = []
  txns.value = []
  detailLoading.value = true
  try {
    const [batchList, txnPage] = await Promise.all([
      batchApi.list({ materialId: row.materialId, warehouseId: row.warehouseId }),
      inventoryApi.txns({ materialId: row.materialId, warehouseId: row.warehouseId, page: 1, size: 10 })
    ])
    batches.value = batchList || []
    txns.value = txnPage?.records || []
  } finally {
    detailLoading.value = false
  }
}

function closeDetail() {
  detailRow.value = null
}

watch(() => route.query.keyword, (value) => {
  if (value != null && String(value) !== keyword.value) {
    keyword.value = String(value)
    reload()
  }
})

onMounted(async () => {
  await loadWarehouses()
  load(true)
})
</script>

<style scoped>
.scan-btn {
  gap: 4px;
  color: #2f6df6;
  background: #eef4ff;
}

.stock-filter {
  margin-bottom: 8px;
}

.stock-filter .el-select {
  width: 100%;
}

.stock-list {
  margin-top: 12px;
}

.stock-card {
  display: block;
  width: 100%;
  text-align: left;
  cursor: pointer;
}

.stock-warning {
  display: inline-block;
  margin-top: 8px;
  padding: 2px 8px;
  color: #d94a4a;
  background: #fef0f0;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 650;
}

.more-btn {
  margin-top: 4px;
  background: #fff;
  border: 1px solid #e6ebf3;
}

.stock-detail-total {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding: 12px 14px;
  color: #6b7586;
  background: #f6f8fc;
  border-radius: 10px;
}

.stock-detail-total strong {
  color: #2f6df6;
  font-size: 24px;
}

.stock-detail-cost {
  margin-top: 6px;
  color: #8a94a6;
  font-size: 12px;
}

.m-qty.small {
  font-size: 14px;
}

.stock-txn {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 0;
  border-bottom: 1px dashed #eef1f6;
}

.stock-txn strong {
  font-size: 13px;
}

.stock-in {
  color: #2f9e62;
  font-weight: 650;
}

.stock-out {
  color: #d94a4a;
  font-weight: 650;
}

:deep(.m-sheet-head .el-button) {
  min-width: 40px;
  min-height: 40px;
  padding: 0;
  font-size: 22px;
}
</style>
