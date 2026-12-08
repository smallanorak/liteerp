<template>
  <div>
    <div class="m-page-head">
      <div>
        <h1 class="m-page-title">待办</h1>
        <div class="m-page-sub">收货、发货和现场异常集中在这里</div>
      </div>
      <el-button circle :loading="loading" aria-label="刷新" @click="refresh">
        <el-icon><Refresh /></el-icon>
      </el-button>
    </div>

    <div v-if="canReceive || canShip || canApprove" class="task-grid">
      <button v-if="canReceive" class="task-card" type="button" @click="$router.push('/m/receive')">
        <span class="task-icon receive">收</span>
        <span>
          <small>待收货</small>
          <strong>{{ mobile.receiptCount }}</strong>
        </span>
      </button>
      <button v-if="canShip" class="task-card" type="button" @click="$router.push('/m/ship')">
        <span class="task-icon ship">发</span>
        <span>
          <small>待发货</small>
          <strong>{{ mobile.shipmentCount }}</strong>
        </span>
      </button>
      <button v-if="canApprove" class="task-card" type="button" @click="$router.push('/workflow/approvals')">
        <span class="task-icon approve">审</span>
        <span>
          <small>待审批</small>
          <strong>{{ mobile.approvalCount }}</strong>
        </span>
      </button>
    </div>

    <button class="expiry-banner" type="button" @click="$router.push('/m/stock')">
      <span>
        <strong>{{ expiring.length }} 个批次临期</strong>
        <small>30 天内到期或已过期，点开库存核对</small>
      </span>
      <span class="expiry-arrow">›</span>
    </button>

    <div class="m-section">
      <div class="m-section-title">最近待处理</div>
      <div v-if="loading" class="m-empty">加载中…</div>
      <template v-else-if="items.length">
        <button v-for="item in items" :key="item.kind + item.id" class="m-card task-row" type="button" @click="openItem(item)">
          <div class="m-card-head">
            <span class="m-name">{{ item.docNo }}</span>
            <span v-if="showCost" class="task-amount">{{ money(item.totalAmount) }}</span>
          </div>
          <div class="m-meta">
            <span>{{ item.kind === 'receive' ? '收货' : '发货' }} · {{ item.partner }}</span>
            <span>{{ item.date }}</span>
          </div>
        </button>
      </template>
      <div v-else class="m-empty">
        <div>当前没有待处理的草稿单</div>
        <div>收货/发货草稿会在这里出现</div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { batchApi, purchaseApi, salesApi } from '../../api'
import { useMobileStore } from '../../stores/mobile'
import { useUserStore } from '../../stores/user'

const router = useRouter()
const userStore = useUserStore()
const mobile = useMobileStore()

const can = (code) => userStore.can(code)
const canReceive = computed(() => can('pur:receipt'))
const canShip = computed(() => can('sal:shipment'))
const canApprove = computed(() => can('menu:workflow'))
const showCost = computed(() => userStore.isAdmin || can('fin:view') || can('rpt:view'))

const expiring = ref([])
const docs = ref([])
const loading = ref(false)

const items = computed(() => docs.value.slice().sort((a, b) => String(b.date).localeCompare(String(a.date))).slice(0, 8))

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

async function load() {
  loading.value = true
  const jobs = [batchApi.expiring(30).then((data) => { expiring.value = data || [] }).catch(() => { expiring.value = [] })]

  if (canReceive.value) {
    jobs.push(purchaseApi.receipts({ page: 1, size: 8, status: 'DRAFT' })
      .then((data) => {
        docs.value.push(...(data?.records || []).map((r) => ({
          kind: 'receive',
          id: r.id,
          docNo: r.docNo,
          partner: r.supplierName || '—',
          date: r.receiptDate || '',
          totalAmount: r.totalAmount
        })))
      })
      .catch(() => {}))
  }

  if (canShip.value) {
    jobs.push(salesApi.shipments({ page: 1, size: 8, status: 'DRAFT' })
      .then((data) => {
        docs.value.push(...(data?.records || []).map((r) => ({
          kind: 'ship',
          id: r.id,
          docNo: r.docNo,
          partner: r.customerName || '—',
          date: r.shipmentDate || '',
          totalAmount: r.totalAmount
        })))
      })
      .catch(() => {}))
  }

  docs.value = []
  await Promise.allSettled(jobs)
  await mobile.refreshBadges()
  loading.value = false
}

function openItem(item) {
  router.push(item.kind === 'receive' ? `/m/receive/${item.id}` : `/m/ship/${item.id}`)
}

function refresh() {
  load()
}

onMounted(load)
</script>

<style scoped>
.task-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(88px, 1fr));
  gap: 8px;
}

.task-card {
  display: flex;
  gap: 10px;
  align-items: center;
  padding: 14px;
  background: #fff;
  border: 1px solid #edf0f5;
  border-radius: 12px;
  text-align: left;
  cursor: pointer;
}

.task-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 38px;
  height: 38px;
  border-radius: 10px;
  font-size: 15px;
  font-weight: 700;
}

.task-icon.receive {
  color: #2f6df6;
  background: #eef4ff;
}

.task-icon.ship {
  color: #2f9e62;
  background: #ecfdf3;
}

.task-icon.approve {
  color: #b7791f;
  background: #fff8eb;
}

.task-card small {
  display: block;
  color: #8a94a6;
  font-size: 12px;
}

.task-card strong {
  display: block;
  margin-top: 2px;
  color: #1f2937;
  font-size: 24px;
  line-height: 1.1;
}

.expiry-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  margin-top: 10px;
  padding: 12px 14px;
  color: #8a5a12;
  background: #fff8eb;
  border: 1px solid #f5e2bd;
  border-radius: 12px;
  text-align: left;
  cursor: pointer;
}

.expiry-banner strong {
  display: block;
  font-size: 14px;
}

.expiry-banner small {
  display: block;
  margin-top: 3px;
  color: #a8782f;
  font-size: 11px;
}

.expiry-arrow {
  font-size: 22px;
}

.task-row {
  display: block;
  width: 100%;
  text-align: left;
  cursor: pointer;
}

.task-amount {
  color: #1f2937;
  font-size: 13px;
  font-weight: 650;
}
</style>
