<template>
  <div>
    <div class="m-page-head">
      <div>
        <h1 class="m-page-title">现场作业</h1>
        <div class="m-page-sub">{{ greeting }}，{{ displayName }} · {{ roleText }}</div>
      </div>
      <el-button circle :loading="refreshing" aria-label="刷新" @click="refresh">
        <el-icon><Refresh /></el-icon>
      </el-button>
    </div>

    <button class="home-scan" type="button" @click="$router.push('/m/scan')">
      <span class="home-scan-icon">
        <el-icon :size="28"><Camera /></el-icon>
      </span>
      <span>
        <strong>扫码作业</strong>
        <small>物料条码 / 单据二维码，扫码即查</small>
      </span>
      <span class="home-scan-arrow">›</span>
    </button>

    <div v-if="isWarehouse" class="home-grid">
      <button class="home-stat" type="button" @click="$router.push('/m/receive')">
        <span class="home-stat-label">待收货</span>
        <span class="home-stat-value">{{ mobile.receiptCount }}</span>
        <span class="home-stat-hint">草稿入库单</span>
      </button>
      <button class="home-stat" type="button" @click="$router.push('/m/ship')">
        <span class="home-stat-label">待发货</span>
        <span class="home-stat-value">{{ mobile.shipmentCount }}</span>
        <span class="home-stat-hint">草稿出库单</span>
      </button>
      <button class="home-stat warn" type="button" @click="$router.push('/m/stock')">
        <span class="home-stat-label">30 天临期</span>
        <span class="home-stat-value">{{ expiring.length }}</span>
        <span class="home-stat-hint">批次预警</span>
      </button>
    </div>

    <div v-if="isManager" class="m-section">
      <div class="m-section-title">经营速览</div>
      <div v-loading="summaryLoading" class="manager-grid">
        <div class="manager-item">
          <span>本月销售</span>
          <strong>{{ money(summary.salesMonth) }}</strong>
        </div>
        <div class="manager-item">
          <span>库存金额</span>
          <strong>{{ money(summary.stockAmount) }}</strong>
        </div>
        <div class="manager-item">
          <span>应收未收</span>
          <strong>{{ money(summary.receivable) }}</strong>
        </div>
        <div class="manager-item">
          <span>应付未付</span>
          <strong>{{ money(summary.payable) }}</strong>
        </div>
      </div>
    </div>

    <div class="m-section">
      <div class="m-section-title">
        快捷入口
        <span v-if="!isWarehouse && !isManager" class="m-chip">查询模式</span>
      </div>
      <div class="home-links">
        <button type="button" @click="$router.push('/m/stock')">查库存</button>
        <button type="button" @click="$router.push('/m/scan')">扫条码</button>
        <button v-if="can('pur:receipt')" type="button" @click="$router.push('/m/receive')">收货</button>
        <button v-if="can('sal:shipment')" type="button" @click="$router.push('/m/ship')">发货</button>
      </div>
    </div>

    <div class="m-section">
      <div class="m-section-title">
        临期预警
        <span v-if="expiring.length" class="m-chip warn">{{ expiring.length }}</span>
      </div>
      <button
        v-for="batch in expiring.slice(0, 4)"
        :key="batch.batchNo + '-' + batch.warehouseName"
        class="m-card home-expiry"
        type="button"
        @click="$router.push({ path: '/m/stock', query: { keyword: batch.materialCode || batch.materialName } })"
      >
        <div class="m-card-head">
          <span class="m-name">{{ batch.materialName }}</span>
          <span :class="batch.shelfDays < 0 ? 'm-danger' : 'm-warn'">
            {{ batch.shelfDays < 0 ? '已过期' : `剩 ${batch.shelfDays} 天` }}
          </span>
        </div>
        <div class="m-meta">
          <span>批次 {{ batch.batchNo }}</span>
          <span>{{ batch.warehouseName }}</span>
        </div>
      </button>
      <div v-if="!expiring.length" class="m-empty">30 天内没有临期批次</div>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Camera } from '@element-plus/icons-vue'
import { batchApi, inventoryApi } from '../../api'
import { useMobileStore } from '../../stores/mobile'
import { useUserStore } from '../../stores/user'

const userStore = useUserStore()
const mobile = useMobileStore()

const can = (code) => userStore.can(code)
const displayName = computed(() => userStore.user?.realName || userStore.user?.username || '同事')
const roleText = computed(() => (userStore.roleNames.length ? userStore.roleNames.join(' / ') : '成员'))
const isWarehouse = computed(() => can('pur:receipt') || can('sal:shipment'))
// 经营速览含销售额、应收应付，只给有报表/财务查看权限的人；审批权限不等于财务可见
const isManager = computed(() => userStore.isAdmin || can('rpt:view') || can('fin:view'))

const expiring = ref([])
const summary = ref({})
const summaryLoading = ref(false)
const refreshing = ref(false)

const greeting = computed(() => {
  const hour = new Date().getHours()
  if (hour < 6) return '夜里好'
  if (hour < 12) return '上午好'
  if (hour < 18) return '下午好'
  return '晚上好'
})

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

async function loadExpiring() {
  try {
    expiring.value = (await batchApi.expiring(30)) || []
  } catch {
    expiring.value = []
  }
}

async function loadSummary() {
  if (!isManager.value) return
  summaryLoading.value = true
  try {
    summary.value = await inventoryApi.summary()
  } catch {
    summary.value = {}
  } finally {
    summaryLoading.value = false
  }
}

async function refresh() {
  refreshing.value = true
  try {
    await Promise.allSettled([mobile.refreshBadges(), loadExpiring(), loadSummary()])
    ElMessage.success('已刷新')
  } finally {
    refreshing.value = false
  }
}

onMounted(() => {
  Promise.allSettled([mobile.refreshBadges(), loadExpiring(), loadSummary()])
})
</script>

<style scoped>
.home-scan {
  display: flex;
  gap: 12px;
  align-items: center;
  width: 100%;
  padding: 16px;
  color: #fff;
  background: linear-gradient(135deg, #2f6df6, #1d4ed8);
  border: 0;
  border-radius: 14px;
  text-align: left;
  cursor: pointer;
  box-shadow: 0 8px 20px rgba(47, 109, 246, 0.2);
}

.home-scan-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  background: rgba(255, 255, 255, 0.16);
  border-radius: 12px;
}

.home-scan strong {
  display: block;
  font-size: 16px;
}

.home-scan small {
  display: block;
  margin-top: 3px;
  color: rgba(255, 255, 255, 0.76);
  font-size: 12px;
}

.home-scan-arrow {
  margin-left: auto;
  font-size: 24px;
  opacity: 0.8;
}

.home-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-top: 12px;
}

.home-stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 12px 10px;
  background: #fff;
  border: 1px solid #edf0f5;
  border-radius: 12px;
  text-align: left;
  cursor: pointer;
}

.home-stat-label {
  color: #6b7586;
  font-size: 12px;
}

.home-stat-value {
  color: #2f6df6;
  font-size: 24px;
  font-weight: 750;
  line-height: 1.2;
}

.home-stat-hint {
  color: #9aa3b2;
  font-size: 11px;
}

.home-stat.warn .home-stat-value {
  color: #d99024;
}

.manager-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.manager-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px;
  background: #fff;
  border: 1px solid #edf0f5;
  border-radius: 12px;
}

.manager-item span {
  color: #8a94a6;
  font-size: 12px;
}

.manager-item strong {
  color: #1f2937;
  font-size: 18px;
  font-variant-numeric: tabular-nums;
}

.home-links {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.home-links button {
  min-height: 44px;
  padding: 0 12px;
  background: #fff;
  border: 1px solid #e6ebf3;
  border-radius: 10px;
  color: #344054;
  font-size: 14px;
  cursor: pointer;
}

.home-expiry {
  display: block;
  width: 100%;
  text-align: left;
  cursor: pointer;
}
</style>
