<template>
  <div class="page" role="region" aria-label="采购订单列表" :aria-busy="loading ? 'true' : 'false'">
    <div class="page-toolbar">
      <el-input v-model="query.keyword" placeholder="单号 / 供应商" clearable style="width: 220px" @keyup.enter="reload" @clear="reload" />
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 140px" @change="reload">
        <el-option label="草稿" value="DRAFT" />
        <el-option label="审批中" value="PENDING" />
        <el-option label="已确认" value="CONFIRMED" />
        <el-option label="已完成" value="CLOSED" />
        <el-option label="已作废" value="CANCELLED" />
      </el-select>
      <DateRangeFilter v-model="query.dateRange" @change="reload" />
      <el-button @click="reload">查询</el-button>
      <ColumnSetting :prefs="colPrefs" />
      <div class="spacer"></div>
      <el-button
        v-if="can('pur:order')"
        :disabled="!draftSelection.length"
        :loading="batchLoading"
        @click="batchSubmit"
      >
        批量提交审批<span v-if="draftSelection.length">（{{ draftSelection.length }}）</span>
      </el-button>
      <el-button v-if="can('pur:order')" type="primary" @click="openCreate"><el-icon><Plus /></el-icon>新建采购订单</el-button>
    </div>

    <div class="card">
      <el-table :data="rows" v-loading="loading" @sort-change="onSortChange" @selection-change="onSelectionChange" stripe border>
        <el-table-column type="selection" width="42" :selectable="(row) => row.status === 'DRAFT'" />
        <el-table-column v-if="colPrefs.showCol('单号')" prop="docNo" label="单号" width="180" sortable="custom" />
        <el-table-column v-if="colPrefs.showCol('供应商')" prop="supplierName" label="供应商" min-width="180" show-overflow-tooltip />
        <el-table-column v-if="colPrefs.showCol('下单日期')" prop="orderDate" label="下单日期" width="120" sortable="custom" />
        <el-table-column v-if="colPrefs.showCol('收货仓库')" prop="warehouseName" label="收货仓库" width="120" />
        <el-table-column v-if="colPrefs.showCol('订单金额')" prop="totalAmount" sortable="custom" label="订单金额" width="130" align="right">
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

    <PurchaseOrderDialog
      v-model="editVisible"
      :order-id="editingId"
      :suppliers="suppliers"
      :warehouses="warehouses"
      :materials="materials"
      @saved="load"
    />
    <ReceiptDialog
      v-model="receiveVisible"
      :order="receiving"
      :warehouses="warehouses"
      :materials="materials"
      @received="load"
    />
    <PurchaseOrderDetailDialog v-model="detailVisible" :detail="detail" />
  </div>
</template>

<script setup>
import ColumnSetting from '../../components/ColumnSetting.vue'
import RowActions from '../../components/RowActions.vue'
import DateRangeFilter from '../../components/DateRangeFilter.vue'
import { withDateRange } from '../../utils/query'
import { useColumnPrefs } from '../../composables/useColumnPrefs'

const colPrefs = useColumnPrefs('pur-orders', ['单号', '供应商', '下单日期', '收货仓库', '订单金额', '状态'])
import { createSortChange } from '../../composables/useTableSort'
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRoute } from 'vue-router'
import { purchaseApi, supplierApi, warehouseApi, materialApi } from '../../api'
import { useUserStore } from '../../stores/user'
import PurchaseOrderDialog from './components/PurchaseOrderDialog.vue'
import ReceiptDialog from './components/ReceiptDialog.vue'
import PurchaseOrderDetailDialog from './components/PurchaseOrderDetailDialog.vue'

const route = useRoute()
const userStore = useUserStore()
const can = (code) => userStore.can(code)

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ page: 1, size: 20, keyword: '', status: '', dateRange: [] })

const onSortChange = createSortChange(query, load)

// 批量提交只认草稿；串行提交，避免同一审批流并发建实例
const selection = ref([])
const batchLoading = ref(false)
const draftSelection = computed(() => selection.value.filter((row) => row.status === 'DRAFT'))

function onSelectionChange(rows) {
  selection.value = rows
}

async function batchSubmit() {
  const rows = draftSelection.value.slice()
  if (!rows.length) return ElMessage.warning('勾选里的单据都不是草稿')
  batchLoading.value = true
  let ok = 0
  const failures = []
  try {
    for (const row of rows) {
      try {
        await purchaseApi.confirmOrder(row.id, { silent: true })
        ok++
      } catch (e) {
        failures.push(`${row.docNo}：${e?.message || '提交失败'}`)
      }
    }
  } finally {
    batchLoading.value = false
  }
  if (!failures.length) {
    ElMessage.success(`已提交 ${ok} 张订单`)
  } else {
    ElMessage.warning(`提交 ${ok} 张成功、${failures.length} 张失败：${failures.slice(0, 3).join('；')}`)
  }
  load()
}

const suppliers = ref([])
const warehouses = ref([])
const materials = ref([])

const editVisible = ref(false)
const editingId = ref(null)

const receiveVisible = ref(false)
const receiving = ref(null)

const detailVisible = ref(false)
const detail = ref(null)

function money(value) {
  return Number(value || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

function statusText(status) {
  return { DRAFT: '草稿', PENDING: '审批中', CONFIRMED: '已确认', CLOSED: '已完成', CANCELLED: '已作废' }[status] || status
}

function statusType(status) {
  return { DRAFT: 'info', PENDING: 'warning', CONFIRMED: 'primary', CLOSED: 'success', CANCELLED: 'danger' }[status] || ''
}

async function load() {
  loading.value = true
  try {
    const data = await purchaseApi.orders(withDateRange(query))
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

function openCreate() {
  editingId.value = null
  editVisible.value = true
}

function openEdit(row) {
  editingId.value = row.id
  editVisible.value = true
}

async function submitOrder(row) {
  // 流程启用且金额达标时返回 { instant:false, instanceId }，否则直接确认
  const res = await purchaseApi.confirmOrder(row.id)
  ElMessage.success(res?.message || (res?.instanceId ? '已提交审批' : '已确认，可继续入库'))
  load()
}

async function remove(row) {
  await purchaseApi.deleteOrder(row.id)
  ElMessage.success('已删除')
  load()
}

async function confirmRemove(row) {
  try {
    await ElMessageBox.confirm(`删除草稿订单 ${row.docNo}？删除后不可恢复。`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  remove(row)
}

/** 行内操作：状态推进动作放主位，编辑/删除/明细收进「更多」 */
function rowActions(row) {
  const more = []
  let primary = null
  if (row.status === 'DRAFT' && can('pur:order')) {
    primary = { label: '提交审批', onClick: () => submitOrder(row) }
    more.push({ key: 'edit', label: '编辑', onClick: () => openEdit(row) })
    more.push({ key: 'remove', label: '删除', danger: true, onClick: () => confirmRemove(row) })
  } else if (row.status === 'CONFIRMED' && can('pur:receipt')) {
    primary = { label: '入库', type: 'success', onClick: () => openReceive(row) }
  }
  more.push({ key: 'detail', label: '明细', onClick: () => openDetail(row) })
  if (!primary) primary = more.pop()
  return { primary, more }
}

async function openDetail(row) {
  detail.value = await purchaseApi.orderDetail(row.id)
  detailVisible.value = true
}

async function openReceive(row) {
  receiving.value = await purchaseApi.orderDetail(row.id)
  receiveVisible.value = true
}

onMounted(async () => {
  load()
  suppliers.value = await supplierApi.list()
  warehouses.value = await warehouseApi.list()
  materials.value = await materialApi.list()
  await openFromQuery()
})

/** 从审批中心带 ?id= 跳过来时，直接开明细，省掉再按单号搜一遍 */
async function openFromQuery() {
  const id = Number(route.query.id)
  if (!id) return
  try {
    await openDetail({ id })
  } catch (e) {
    ElMessage.warning('未找到该单据，可能已删除或没有查看权限')
  }
}
</script>

<style scoped>
.pager {
  margin-top: 14px;
  justify-content: flex-end;
  display: flex;
}
</style>