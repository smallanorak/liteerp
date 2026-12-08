<template>
  <div>
    <div class="m-page-head">
      <div>
        <h1 class="m-page-title">{{ isReceive ? '待收货' : '待发货' }}</h1>
        <div class="m-page-sub">{{ isReceive ? '供应商到货后逐单核对' : '装车前逐单核对' }}</div>
      </div>
      <el-button circle :loading="loading" aria-label="刷新" @click="load">
        <el-icon><Refresh /></el-icon>
      </el-button>
    </div>

    <div class="m-search">
      <el-input
        v-model="keyword"
        size="large"
        :placeholder="isReceive ? '单号 / 订单号 / 供应商' : '单号 / 订单号 / 客户'"
        clearable
        @keyup.enter="load"
        @clear="load"
      />
      <el-button type="primary" size="large" :loading="loading" @click="load">查询</el-button>
    </div>

    <div class="m-hint">只显示草稿单；确认后不可在移动端撤回，差异走异常反馈。</div>

    <div v-if="rows.length">
      <button v-for="row in rows" :key="row.id" class="m-card doc-card" type="button" @click="openDoc(row)">
        <div class="m-card-head">
          <span class="m-name">{{ row.docNo }}</span>
          <span class="m-chip">草稿</span>
        </div>
        <div class="m-meta">
          <span>{{ isReceive ? row.supplierName : row.customerName }}</span>
          <span>{{ isReceive ? row.receiptDate : row.shipmentDate }}</span>
        </div>
        <div class="doc-bottom">
          <span>{{ row.orderNo || '无来源订单' }} · {{ row.warehouseName }}</span>
          <strong v-if="showCost">{{ money(row.totalAmount) }}</strong>
        </div>
      </button>
    </div>

    <div v-else-if="!loading" class="m-empty">
      <div>没有待处理的草稿单</div>
      <div>{{ isReceive ? '采购订单生成收货草稿后会出现在这里' : '销售订单生成发货草稿后会出现在这里' }}</div>
    </div>

    <button v-if="rows.length < total" class="m-btn block more-btn" type="button" :disabled="loadingMore" @click="loadMore">
      {{ loadingMore ? '加载中…' : `加载更多（${rows.length}/${total}）` }}
    </button>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { purchaseApi, salesApi } from '../../api'
import { useMobileStore } from '../../stores/mobile'
import { useUserStore } from '../../stores/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const mobile = useMobileStore()

const isReceive = computed(() => route.meta.docType === 'receive')
const showCost = computed(() => userStore.isAdmin || userStore.can('fin:view') || userStore.can('rpt:view'))

const keyword = ref('')
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = 20
const loading = ref(false)
const loadingMore = ref(false)

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

async function load(reset = true) {
  if (reset) {
    page.value = 1
    loading.value = true
  } else {
    loadingMore.value = true
  }
  try {
    const params = { page: page.value, size, status: 'DRAFT', keyword: keyword.value.trim() || undefined }
    const data = isReceive.value ? await purchaseApi.receipts(params) : await salesApi.shipments(params)
    const records = data?.records || []
    rows.value = reset ? records : rows.value.concat(records)
    total.value = Number(data?.total || 0)
    mobile.refreshBadges()
  } finally {
    loading.value = false
    loadingMore.value = false
  }
}

function loadMore() {
  page.value += 1
  load(false)
}

function openDoc(row) {
  router.push(isReceive.value ? `/m/receive/${row.id}` : `/m/ship/${row.id}`)
}

onMounted(() => load(true))
</script>

<style scoped>
.doc-card {
  display: block;
  width: 100%;
  text-align: left;
  cursor: pointer;
}

.doc-bottom {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  margin-top: 8px;
  color: #8a94a6;
  font-size: 11px;
}

.doc-bottom span {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.doc-bottom strong {
  color: #1f2937;
  font-size: 14px;
  white-space: nowrap;
}

.more-btn {
  margin-top: 4px;
  background: #fff;
  border: 1px solid #e6ebf3;
}
</style>
