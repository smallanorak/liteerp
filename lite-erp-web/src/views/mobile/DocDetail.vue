<template>
  <div class="doc-page">
    <div class="m-page-head">
      <div class="doc-title-wrap">
        <el-button circle aria-label="返回" @click="backToList">←</el-button>
        <div>
          <h1 class="m-page-title">{{ isReceive ? '收货核对' : '发货核对' }}</h1>
          <div class="m-page-sub">{{ detail.docNo || '单据加载中…' }}</div>
        </div>
      </div>
      <span class="m-chip" :class="detail.status === 'CONFIRMED' ? '' : 'warn'">
        {{ statusText(detail.status) }}
      </span>
    </div>

    <div v-if="loadError" class="m-empty">
      <div>{{ loadError }}</div>
      <el-button type="primary" @click="load">重新加载</el-button>
    </div>

    <template v-else-if="detail.id || loading">
      <div class="m-card doc-head">
        <div class="doc-head-row">
          <span>{{ isReceive ? '供应商' : '客户' }}</span>
          <strong>{{ isReceive ? detail.supplierName : detail.customerName }}</strong>
        </div>
        <div class="doc-head-row">
          <span>仓库</span>
          <strong>{{ detail.warehouseName || '—' }}</strong>
        </div>
        <div class="doc-head-row">
          <span>业务日期</span>
          <strong>{{ isReceive ? detail.receiptDate : detail.shipmentDate }}</strong>
        </div>
        <div class="doc-head-row">
          <span>来源订单</span>
          <strong>{{ detail.orderNo || '—' }}</strong>
        </div>
        <div v-if="showCost" class="doc-head-row total">
          <span>单据金额</span>
          <strong>{{ money(detail.totalAmount) }}</strong>
        </div>
      </div>

      <div class="m-section">
        <div class="m-section-title">
          逐项核对
          <span class="m-chip">{{ checkedKeys.length }}/{{ items.length }}</span>
        </div>
        <div class="m-hint check-hint">
          <label class="check-all">
            <input type="checkbox" :checked="allChecked" @change="toggleAll" />
            全部核对完
          </label>
          <span>逐项点过再确认，确认后库存与往来账一起过账。</span>
        </div>

        <div v-if="loading" class="m-empty">加载中…</div>
        <div v-else-if="!items.length" class="m-empty">单据没有明细行</div>
        <div
          v-for="(line, index) in items"
          :key="line.id || index"
          class="m-check-row"
          :class="{ checked: isChecked(index) }"
        >
          <input
            :id="`line-${index}`"
            type="checkbox"
            :checked="isChecked(index)"
            :disabled="detail.status === 'CONFIRMED'"
            @change="toggleLine(index)"
          />
          <label class="m-check-main" :for="`line-${index}`">
            <span class="m-check-title">
              <span class="m-name">{{ line.materialName || line.materialCode }}</span>
              <strong class="line-qty">{{ num(line.qty) }} {{ line.unitName }}</strong>
            </span>
            <span class="m-meta">
              <span>{{ line.materialCode }}</span>
              <span v-if="line.batchNo">批次 {{ line.batchNo }}</span>
              <span v-else>无批次</span>
            </span>
            <span v-if="line.expiryDate || line.productionDate" class="m-meta">
              <span>{{ line.productionDate ? `生产 ${line.productionDate}` : '' }}</span>
              <span>{{ line.expiryDate ? `到期 ${line.expiryDate}` : '' }}</span>
            </span>
            <span v-if="showCost" class="line-price">
              {{ money(line.price) }} × {{ num(line.qty) }} = {{ money(line.amount) }}
              <span v-if="isReceive === false && line.costAmount != null">成本 {{ money(line.costAmount) }}</span>
            </span>
          </label>
        </div>

        <div v-if="!isReceive && batchMissing.length" class="doc-batch-warn">
          <strong>批次未指定</strong>
          <span>{{ batchMissing.join('、') }} 启用了批次管理，需要在电脑端补齐批次后再确认发货。</span>
        </div>
      </div>

      <div v-if="!loading" class="doc-note">
        <strong>{{ isReceive ? '收货差异' : '发货差异' }}</strong>
        <span>数量不一致、批次不符或包装破损，先不要确认，按异常反馈登记后再处理。</span>
      </div>
    </template>

    <div v-if="detail.id" class="doc-confirm-bar">
      <div class="doc-confirm-info">
        <span>{{ detail.status === 'CONFIRMED' ? '已过账，不可重复确认' : `已核对 ${checkedKeys.length}/${items.length} 项` }}</span>
        <strong v-if="showCost && detail.status !== 'CONFIRMED'">{{ money(detail.totalAmount) }}</strong>
      </div>
      <button
        class="m-btn primary block"
        type="button"
        :disabled="!allChecked || confirming || batchMissing.length > 0 || detail.status === 'CONFIRMED'"
        @click="confirmDoc"
      >
        {{ confirming ? '过账中…' : detail.status === 'CONFIRMED' ? '已确认' : (isReceive ? '确认收货' : '确认发货') }}
      </button>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { materialApi, purchaseApi, salesApi } from '../../api'
import { useMobileStore } from '../../stores/mobile'
import { useUserStore } from '../../stores/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const mobile = useMobileStore()

const isReceive = computed(() => route.meta.docType === 'receive')
const showCost = computed(() => userStore.isAdmin || userStore.can('fin:view') || userStore.can('rpt:view'))

const detail = ref({})
const loading = ref(false)
const loadError = ref('')
const confirming = ref(false)
const checkedKeys = ref([])
/** 发货单缺少批次的行：后端确认时批次管理物料必须指明批次，移动端只提示去电脑端补 */
const batchMissing = ref([])

const items = computed(() => detail.value.items || [])
const allChecked = computed(() => items.value.length > 0 && checkedKeys.value.length === items.value.length)

function num(v) {
  return Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 4 })
}

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

function statusText(status) {
  return { DRAFT: '草稿', CONFIRMED: '已确认', CANCELLED: '已取消' }[status] || status || '—'
}

function isChecked(index) {
  return checkedKeys.value.includes(index)
}

function toggleLine(index) {
  if (detail.value.status === 'CONFIRMED') return
  checkedKeys.value = isChecked(index)
    ? checkedKeys.value.filter((x) => x !== index)
    : checkedKeys.value.concat(index)
}

function toggleAll(event) {
  if (detail.value.status === 'CONFIRMED') return
  checkedKeys.value = event.target.checked ? items.value.map((_, index) => index) : []
}

/**
 * 发货明细不携带 batchManaged 标记，只能按物料编码回查一次主数据。
 * 只为缺批次的行查，常规单据不会产生额外请求。
 */
async function checkShipBatch(rows) {
  batchMissing.value = []
  if (isReceive.value || !rows?.length) return
  const missing = rows.filter((row) => !row.batchNo)
  if (!missing.length) return
  const names = await Promise.all(missing.map(async (row) => {
    try {
      const list = (await materialApi.search(row.materialCode, 5)) || []
      const hit = list.find((m) => m.code === row.materialCode) || list[0]
      return hit?.batchManaged === 1 || hit?.batchManaged === true ? (row.materialName || row.materialCode) : null
    } catch {
      return null
    }
  }))
  batchMissing.value = names.filter(Boolean)
}

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const data = isReceive.value
      ? await purchaseApi.receiptDetail(route.params.id)
      : await salesApi.shipmentDetail(route.params.id)
    // 后端把抬头和明细拆成 { receipt/shipment, items }，移动端页面按一个对象消费
    const header = data?.receipt || data?.shipment || data
    detail.value = { ...header, items: data?.items || [] }
    checkedKeys.value = []
    await checkShipBatch(detail.value.items)
    mobile.refreshBadges()
  } catch (e) {
    loadError.value = e?.response?.data?.message || '单据加载失败，可能已被处理或网络中断'
    detail.value = {}
  } finally {
    loading.value = false
  }
}

async function confirmDoc() {
  if (!allChecked.value || confirming.value) return
  const label = isReceive.value ? '确认收货' : '确认发货'
  try {
    await ElMessageBox.confirm(
      `${label} ${detail.value.docNo}？库存与往来账会一起过账，确认后不能直接撤回。`,
      label,
      { confirmButtonText: label, cancelButtonText: '再核对一下', type: 'warning' }
    )
  } catch {
    return
  }

  confirming.value = true
  try {
    if (isReceive.value) {
      await purchaseApi.confirmReceipt(detail.value.id)
    } else {
      await salesApi.confirmShipment(detail.value.id)
    }
    ElMessage.success(`${label}成功`)
    mobile.refreshBadges()
    navigateToList(true)
  } catch (e) {
    // 网络抖动或并发确认：重新拉状态；已是 CONFIRMED 按成功处理，仍是 DRAFT 才允许重试
    const failMsg = e?.response?.data?.msg || e?.message || ''
    try {
      const fresh = isReceive.value
        ? await purchaseApi.receiptDetail(detail.value.id)
        : await salesApi.shipmentDetail(detail.value.id)
      const freshHeader = fresh?.receipt || fresh?.shipment || fresh
      detail.value = { ...freshHeader, items: fresh?.items || [] }
      checkedKeys.value = items.value.map((_, index) => index)
      await checkShipBatch(detail.value.items)
      if (freshHeader?.status === 'CONFIRMED') {
        ElMessage.success('单据已确认，按成功处理')
        mobile.refreshBadges()
        navigateToList(true)
      } else {
        ElMessage.error(failMsg ? `确认失败：${failMsg}` : '确认失败，单据仍是草稿，请核对后再试')
      }
    } catch {
      ElMessage.error('确认结果未取到，请回列表刷新后再处理')
    }
  } finally {
    confirming.value = false
  }
}

function navigateToList(replace = false) {
  const name = isReceive.value ? 'mobileReceive' : 'mobileShip'
  if (replace) {
    router.replace({ name })
  } else {
    router.push({ name })
  }
}

function backToList() {
  navigateToList(false)
}

onMounted(load)
</script>

<style scoped>
.doc-page {
  padding-bottom: 76px;
}

.doc-title-wrap {
  display: flex;
  gap: 8px;
  align-items: center;
  min-width: 0;
}

.doc-title-wrap .m-page-title {
  font-size: 16px;
}

.doc-head {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.doc-head-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  color: #8a94a6;
  font-size: 12px;
}

.doc-head-row strong {
  overflow: hidden;
  color: #344054;
  font-size: 13px;
  font-weight: 600;
  text-align: right;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.doc-head-row.total {
  padding-top: 8px;
  border-top: 1px dashed #eef1f6;
}

.doc-head-row.total strong {
  color: #1f2937;
  font-size: 17px;
}

.check-hint {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  align-items: center;
}

.check-all {
  display: inline-flex;
  gap: 5px;
  align-items: center;
  color: #344054;
  font-weight: 600;
  white-space: nowrap;
}

.check-all input {
  width: 18px;
  height: 18px;
  accent-color: #2f6df6;
}

.m-check-row {
  cursor: pointer;
}

.m-check-row.checked {
  padding: 10px 8px;
  margin: 0 -8px;
  background: #f4f8ff;
  border-radius: 8px;
}

.m-check-main {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.line-qty {
  color: #2f6df6;
  font-size: 14px;
  white-space: nowrap;
}

.line-price {
  color: #6b7586;
  font-size: 11px;
  line-height: 1.5;
}

.doc-note {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px 14px;
  color: #8a5a12;
  background: #fff8eb;
  border: 1px solid #f5e2bd;
  border-radius: 12px;
}

.doc-note strong {
  font-size: 13px;
}

.doc-note span {
  font-size: 11px;
  line-height: 1.6;
}

.doc-batch-warn {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-top: 10px;
  padding: 10px 12px;
  color: #b42318;
  font-size: 11px;
  line-height: 1.6;
  background: #fef3f2;
  border: 1px solid #fecdca;
  border-radius: 10px;
}

.doc-batch-warn strong {
  font-size: 12px;
}

.doc-confirm-bar {
  position: fixed;
  z-index: 1850;
  right: 0;
  bottom: calc(64px + env(safe-area-inset-bottom));
  left: 0;
  max-width: 560px;
  margin: 0 auto;
  padding: 10px 14px;
  background: rgba(255, 255, 255, 0.97);
  border-top: 1px solid #e8ecf3;
  box-shadow: 0 -4px 16px rgba(16, 24, 40, 0.06);
  backdrop-filter: blur(10px);
}

.doc-confirm-info {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 8px;
  color: #8a94a6;
  font-size: 12px;
}

.doc-confirm-info strong {
  color: #1f2937;
  font-size: 16px;
}

:deep(.doc-title-wrap .el-button) {
  flex: 0 0 auto;
  min-width: 34px;
  min-height: 34px;
  padding: 0;
  font-size: 18px;
}
</style>
