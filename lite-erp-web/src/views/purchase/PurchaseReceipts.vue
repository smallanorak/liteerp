<template>
  <div class="page" role="region" aria-label="采购入库列表" :aria-busy="loading ? 'true' : 'false'">
    <div class="page-toolbar">
      <el-input v-model="query.keyword" placeholder="单号 / 供应商 / 订单号" clearable style="width: 240px"
        @keyup.enter="reload" @clear="reload" />
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 130px" @change="reload">
        <el-option label="草稿" value="DRAFT" />
        <el-option label="已入库" value="CONFIRMED" />
        <el-option label="已红冲" value="REVERSED" />
        <el-option label="已作废" value="CANCELLED" />
      </el-select>
      <DateRangeFilter v-model="query.dateRange" @change="reload" />
      <el-button @click="reload">查询</el-button>
      <ColumnSetting :prefs="colPrefs" />
      <div class="spacer"></div>
      <span class="muted">入库单由采购订单生成，确认后自动增加库存并生成应付</span>
    </div>

    <div class="card">
      <el-table :data="rows" v-loading="loading" @sort-change="onSortChange" stripe border>
        <el-table-column v-if="colPrefs.showCol('入库单号')" prop="docNo" label="入库单号" width="180" sortable="custom" />
        <el-table-column v-if="colPrefs.showCol('来源订单')" prop="orderNo" label="来源订单" width="180" />
        <el-table-column v-if="colPrefs.showCol('供应商')" prop="supplierName" label="供应商" min-width="170" show-overflow-tooltip />
        <el-table-column v-if="colPrefs.showCol('仓库')" prop="warehouseName" label="仓库" width="110" />
        <el-table-column v-if="colPrefs.showCol('入库日期')" prop="receiptDate" label="入库日期" width="120" sortable="custom" />
        <el-table-column v-if="colPrefs.showCol('金额')" prop="totalAmount" sortable="custom" label="金额" width="140" align="right">
          <template #default="{ row }">{{ money(row.totalAmount) }}</template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('状态')" label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="150" fixed="right">
          <template #default="{ row }">
            <RowActions :primary="rowActions(row).primary" :more="rowActions(row).more" />
          </template>
        </el-table-column>
      </el-table>

      <el-pagination class="pager" layout="total, sizes, prev, pager, next" :total="total"
        :current-page="query.page" :page-size="query.size" :page-sizes="[20, 50, 100]"
        @size-change="(s) => { query.size = s; query.page = 1; load() }"
        @current-change="(p) => { query.page = p; load() }" />
    </div>

    <el-dialog v-model="detailVisible" title="入库单明细" width="760px">
      <el-table :data="detail?.items || []" border size="small">
        <el-table-column prop="materialCode" label="编码" width="110" />
        <el-table-column prop="materialName" label="物料" min-width="170" />
        <el-table-column prop="unitName" label="单位" width="70" />
        <el-table-column prop="qty" label="数量" width="120" align="right" />
        <el-table-column prop="price" label="单价" width="120" align="right" />
        <el-table-column prop="amount" label="金额" width="120" align="right" />
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup>
import ColumnSetting from '../../components/ColumnSetting.vue'
import RowActions from '../../components/RowActions.vue'
import DateRangeFilter from '../../components/DateRangeFilter.vue'
import { withDateRange } from '../../utils/query'
import { useColumnPrefs } from '../../composables/useColumnPrefs'

const colPrefs = useColumnPrefs('pur-receipts', ['入库单号', '来源订单', '供应商', '仓库', '入库日期', '金额', '状态'])
import { createSortChange } from '../../composables/useTableSort'
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { purchaseApi } from '../../api'
import { useUserStore } from '../../stores/user'

const userStore = useUserStore()
const can = (code) => userStore.can(code)

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ page: 1, size: 20, keyword: '', status: '', dateRange: [] })

const onSortChange = createSortChange(query, load)
const detail = ref(null)
const detailVisible = ref(false)

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
function statusText(s) {
  return { DRAFT: '草稿', CONFIRMED: '已入库', REVERSED: '已红冲', CANCELLED: '已作废' }[s] || s
}
function statusType(s) {
  return { DRAFT: 'info', CONFIRMED: 'success', REVERSED: 'warning', CANCELLED: 'danger' }[s] || ''
}

async function load() {
  loading.value = true
  try {
    const data = await purchaseApi.receipts(withDateRange(query))
    rows.value = data.records
    total.value = data.total
  } finally {
    loading.value = false
  }
}

function reload() {
  query.page = 1
  load()
}

async function confirm(row) {
  await purchaseApi.confirmReceipt(row.id)
  ElMessage.success('入库完成')
  load()
}

async function cancel(row) {
  await purchaseApi.cancelReceipt(row.id)
  ElMessage.success('已作废')
  load()
}

async function reverse(row) {
  let reason
  try {
    const res = await ElMessageBox.prompt(
      `红冲会把这张单的入库数量全部退回，并作废对应应付凭证。此操作不可撤销。`,
      `红冲入库单 ${row.docNo}`,
      {
        inputPlaceholder: '如：供应商退货 / 数量录错',
        inputValidator: (v) => (v && v.trim() ? true : '请填写红冲原因'),
        confirmButtonText: '确认红冲',
        cancelButtonText: '取消',
        type: 'warning'
      }
    )
    reason = res.value.trim()
  } catch {
    return
  }
  await purchaseApi.reverseReceipt(row.id, reason)
  ElMessage.success('已红冲，库存与应付已同步冲回')
  load()
}

async function openDetail(row) {
  detail.value = await purchaseApi.receiptDetail(row.id)
  detailVisible.value = true
}

/** 打印页是独立路由，用新窗口打开，避免打印时带着侧边栏 */
function printDoc(row) {
  window.open(`#/print/pur-receipt/${row.id}`, '_blank')
}


async function confirmCancel(row) {
  try {
    await ElMessageBox.confirm(`作废入库单 ${row.docNo}？作废后不影响库存，但不能再确认`, '作废确认', {
      type: 'warning',
      confirmButtonText: '作废',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  cancel(row)
}

/** 行内操作：状态推进动作放主位，作废/明细/打印收进「更多」 */
function rowActions(row) {
  const more = []
  let primary = null
  if (row.status === 'DRAFT' && can('pur:receipt')) {
    primary = { label: '确认入库', onClick: () => confirm(row) }
    more.push({ key: 'cancel', label: '作废', danger: true, onClick: () => confirmCancel(row) })
  } else if (row.status === 'CONFIRMED' && can('pur:reverse')) {
    primary = { label: '红冲', type: 'warning', onClick: () => reverse(row) }
  }
  more.push({ key: 'detail', label: '明细', onClick: () => openDetail(row) })
  more.push({ key: 'print', label: '打印', onClick: () => printDoc(row) })
  if (!primary) primary = more.shift()
  return { primary, more }
}
onMounted(load)
</script>

<style scoped>
.pager {
  margin-top: 14px;
  justify-content: flex-end;
  display: flex;
}
</style>