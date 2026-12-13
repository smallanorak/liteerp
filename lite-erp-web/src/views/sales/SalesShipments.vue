<template>
  <div class="page" role="region" aria-label="销售出库列表" :aria-busy="loading ? 'true' : 'false'">
    <div class="page-toolbar">
      <el-input v-model="query.keyword" placeholder="单号 / 客户 / 订单号" clearable style="width: 240px"
        @keyup.enter="reload" @clear="reload" />
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 130px" @change="reload">
        <el-option label="草稿" value="DRAFT" />
        <el-option label="已出库" value="CONFIRMED" />
        <el-option label="已红冲" value="REVERSED" />
        <el-option label="已作废" value="CANCELLED" />
      </el-select>
      <DateRangeFilter v-model="query.dateRange" @change="reload" />
      <el-button @click="reload">查询</el-button>
      <ColumnSetting :prefs="colPrefs" />
      <div class="spacer"></div>
      <span class="muted">确认出库后按移动加权平均结转成本，并自动生成应收</span>
    </div>

    <div class="card">
      <el-table :data="rows" v-loading="loading" @sort-change="onSortChange" stripe border>
        <el-table-column v-if="colPrefs.showCol('出库单号')" prop="docNo" label="出库单号" width="180" sortable="custom" />
        <el-table-column v-if="colPrefs.showCol('来源订单')" prop="orderNo" label="来源订单" width="180" />
        <el-table-column v-if="colPrefs.showCol('客户')" prop="customerName" label="客户" min-width="170" show-overflow-tooltip />
        <el-table-column v-if="colPrefs.showCol('仓库')" prop="warehouseName" label="仓库" width="110" />
        <el-table-column v-if="colPrefs.showCol('出库日期')" prop="shipmentDate" label="出库日期" width="120" sortable="custom" />
        <el-table-column v-if="colPrefs.showCol('销售额')" prop="totalAmount" sortable="custom" label="销售额" width="120" align="right">
          <template #default="{ row }">{{ money(row.totalAmount) }}</template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('成本')" prop="costAmount" label="成本" width="120" align="right">
          <template #default="{ row }">{{ money(row.costAmount) }}</template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('状态')" label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.status === 'DRAFT' && can('sal:shipment')" link type="primary" @click="confirm(row)">确认出库</el-button>
            <el-button v-if="row.status === 'DRAFT' && can('sal:shipment')" link type="danger" @click="cancel(row)">作废</el-button>
            <el-button v-if="row.status === 'CONFIRMED' && can('sal:reverse')" link type="warning" @click="reverse(row)">红冲</el-button>
            <el-button link type="info" @click="openDetail(row)">明细</el-button>
            <el-button link type="primary" @click="printDoc(row)">打印</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination class="pager" layout="total, sizes, prev, pager, next" :total="total"
        :current-page="query.page" :page-size="query.size" :page-sizes="[20, 50, 100]"
        @size-change="(s) => { query.size = s; query.page = 1; load() }"
        @current-change="(p) => { query.page = p; load() }" />
    </div>

    <el-dialog v-model="detailVisible" title="出库单明细" width="760px">
      <el-table :data="detail?.items || []" border size="small">
        <el-table-column prop="materialCode" label="编码" width="110" />
        <el-table-column prop="materialName" label="物料" min-width="170" />
        <el-table-column prop="qty" label="数量" width="120" align="right" />
        <el-table-column prop="price" label="售价" width="110" align="right" />
        <el-table-column prop="amount" label="销售额" width="120" align="right" />
        <el-table-column prop="costAmount" label="成本" width="110" align="right" />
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

const colPrefs = useColumnPrefs('sal-shipments', ['出库单号', '来源订单', '客户', '仓库', '出库日期', '销售额', '成本', '状态'])
import { createSortChange } from '../../composables/useTableSort'
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { salesApi } from '../../api'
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
  return { DRAFT: '草稿', CONFIRMED: '已出库', REVERSED: '已红冲', CANCELLED: '已作废' }[s] || s
}
function statusType(s) {
  return { DRAFT: 'info', CONFIRMED: 'success', REVERSED: 'warning', CANCELLED: 'danger' }[s] || ''
}

async function load() {
  loading.value = true
  try {
    const data = await salesApi.shipments(withDateRange(query))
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
  await salesApi.confirmShipment(row.id)
  ElMessage.success('出库完成')
  load()
}

async function cancel(row) {
  await salesApi.cancelShipment(row.id)
  ElMessage.success('已作废')
  load()
}

async function reverse(row) {
  let reason
  try {
    const res = await ElMessageBox.prompt(
      '红冲会把这张单的出库数量全部退回库存（按原出库成本入账），并作废对应应收凭证。此操作不可撤销。',
      `红冲出库单 ${row.docNo}`,
      {
        inputPlaceholder: '如：客户退货 / 发错货',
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
  await salesApi.reverseShipment(row.id, reason)
  ElMessage.success('已红冲，库存与应收已同步冲回')
  load()
}

async function openDetail(row) {
  detail.value = await salesApi.shipmentDetail(row.id)
  detailVisible.value = true
}

/** 打印页是独立路由，用新窗口打开，避免打印时带着侧边栏 */
function printDoc(row) {
  window.open(`#/print/sal-shipment/${row.id}`, '_blank')
}


async function confirmCancel(row) {
  try {
    await ElMessageBox.confirm(`作废出库单 ${row.docNo}？作废后不影响库存，但不能再确认`, '作废确认', {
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
  if (row.status === 'DRAFT' && can('sal:shipment')) {
    primary = { label: '确认出库', onClick: () => confirm(row) }
    more.push({ key: 'cancel', label: '作废', danger: true, onClick: () => confirmCancel(row) })
  } else if (row.status === 'CONFIRMED' && can('sal:reverse')) {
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