<template>
  <div class="page" role="region" aria-label="销售退货列表" :aria-busy="loading ? 'true' : 'false'">
    <div class="page-toolbar">
      <el-input v-model="query.keyword" placeholder="单号 / 客户" clearable style="width: 240px"
        @keyup.enter="reload" @clear="reload" />
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 140px" @change="reload">
        <el-option label="草稿" value="DRAFT" />
        <el-option label="已确认" value="CONFIRMED" />
        <el-option label="已红冲" value="REVERSED" />
        <el-option label="已作废" value="CANCELLED" />
      </el-select>
      <DateRangeFilter v-model="query.dateRange" @change="reload" />
      <el-button @click="reload">查询</el-button>
      <ColumnSetting :prefs="colPrefs" />
      <div class="spacer"></div>
      <el-button type="primary" :disabled="!can('sal:return')" @click="openCreate">新建退货单</el-button>
    </div>

    <div class="card">
      <el-table :data="rows" v-loading="loading" @sort-change="onSortChange" stripe border>
        <el-table-column v-if="colPrefs.showCol('退货单号')" prop="docNo" label="退货单号" width="180" sortable="custom" />
        <el-table-column v-if="colPrefs.showCol('原出库单')" prop="shipmentNo" label="原出库单" width="180" />
        <el-table-column v-if="colPrefs.showCol('客户')" prop="customerName" label="客户" min-width="160" show-overflow-tooltip />
        <el-table-column v-if="colPrefs.showCol('退货日期')" prop="returnDate" label="退货日期" width="115" sortable="custom" />
        <el-table-column v-if="colPrefs.showCol('金额')" prop="totalAmount" sortable="custom" label="金额" width="140" align="right">
          <template #default="{ row }">{{ money(row.totalAmount) }}</template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('状态')" label="状态" width="95" align="center">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.status === 'DRAFT'" link type="primary" @click="confirm(row)">确认退货</el-button>
            <el-button v-if="row.status === 'DRAFT'" link type="danger" @click="cancel(row)">作废</el-button>
            <el-button v-if="row.status === 'CONFIRMED' && can('sal:reverse')" link type="warning"
              @click="reverse(row)">红冲</el-button>
            <el-button link type="info" @click="openDetail(row)">明细</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination class="pager" layout="total, sizes, prev, pager, next" :total="total"
        :current-page="query.page" :page-size="query.size" :page-sizes="[20, 50, 100]"
        @size-change="(s) => { query.size = s; query.page = 1; load() }"
        @current-change="(p) => { query.page = p; load() }" />
    </div>

    <el-dialog v-model="formVisible" title="新建销售退货单" width="820px" :close-on-click-modal="false">
      <el-form label-width="90px">
        <el-form-item label="原出库单" required>
          <el-select v-model="form.shipmentId" filterable placeholder="选择已确认的出库单"
            style="width: 100%" @change="loadDraft">
            <el-option v-for="r in shipments" :key="r.id" :value="r.id"
              :label="`${r.docNo} · ${r.customerName} · ${money(r.totalAmount)}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="退货日期">
          <el-date-picker v-model="form.returnDate" type="date" value-format="YYYY-MM-DD" style="width: 200px" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" placeholder="如：客户退回不合格品" />
        </el-form-item>
      </el-form>

      <el-table :data="form.items" border size="small">
        <el-table-column prop="materialCode" label="编码" width="110" />
        <el-table-column prop="materialName" label="物料" min-width="150" />
        <el-table-column prop="qty" label="可退数量" width="100" align="right" />
        <el-table-column label="本次退货" width="130">
          <template #default="{ row }">
            <el-input-number v-model="row.returnQty" :min="0" :max="Number(row.qty)" :precision="2"
              :controls="false" style="width: 100%" />
          </template>
        </el-table-column>
        <el-table-column prop="price" label="单价" width="100" align="right" />
      </el-table>

      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存草稿</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="detailVisible" title="退货单明细" width="760px">
      <el-table :data="detail?.items || []" border size="small">
        <el-table-column prop="materialCode" label="编码" width="110" />
        <el-table-column prop="materialName" label="物料" min-width="160" />
        <el-table-column prop="qty" label="数量" width="100" align="right" />
        <el-table-column prop="price" label="单价" width="100" align="right" />
        <el-table-column prop="costAmount" label="回补成本" width="120" align="right" />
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

const colPrefs = useColumnPrefs('sal-returns', ['退货单号', '原出库单', '客户', '退货日期', '金额', '状态'])
import { createSortChange } from '../../composables/useTableSort'
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { salReturnApi, salesApi } from '../../api'
import { useUserStore } from '../../stores/user'

const userStore = useUserStore()
const can = (code) => userStore.can(code)

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ page: 1, size: 20, keyword: '', status: '', dateRange: [] })

const onSortChange = createSortChange(query, load)

const shipments = ref([])
const formVisible = ref(false)
const saving = ref(false)
const form = reactive({ shipmentId: null, returnDate: today(), remark: '', items: [] })

const detail = ref(null)
const detailVisible = ref(false)

function today() {
  return new Date().toISOString().slice(0, 10)
}
function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
function statusText(s) {
  return { DRAFT: '草稿', CONFIRMED: '已退货', REVERSED: '已红冲', CANCELLED: '已作废' }[s] || s
}
function statusType(s) {
  return { DRAFT: 'info', CONFIRMED: 'success', REVERSED: 'warning', CANCELLED: 'danger' }[s] || ''
}

async function load() {
  loading.value = true
  try {
    const data = await salReturnApi.page(withDateRange(query))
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

async function openCreate() {
  form.shipmentId = null
  form.returnDate = today()
  form.remark = ''
  form.items = []
  formVisible.value = true
  shipments.value = (await salesApi.shipments({ page: 1, size: 100, status: 'CONFIRMED' })).records
}

async function loadDraft(shipmentId) {
  const data = await salReturnApi.draft(shipmentId)
  form.items = (data.items || []).map((item) => ({ ...item, returnQty: 0 }))
}

async function save() {
  const items = form.items
    .filter((i) => Number(i.returnQty) > 0)
    .map((i) => ({ shipmentItemId: i.shipmentItemId, qty: i.returnQty, batchNo: i.batchNo }))
  if (!form.shipmentId) return ElMessage.warning('请选择原出库单')
  if (!items.length) return ElMessage.warning('请填写至少一行退货数量')
  saving.value = true
  try {
    await salReturnApi.save({ shipmentId: form.shipmentId, returnDate: form.returnDate, remark: form.remark, items })
    ElMessage.success('退货单已保存，确认后才会回补库存')
    formVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

async function confirm(row) {
  await salReturnApi.confirm(row.id)
  ElMessage.success('退货已确认，库存已回补、应收已冲减')
  load()
}
async function cancel(row) {
  await salReturnApi.cancel(row.id)
  ElMessage.success('已作废')
  load()
}
async function reverse(row) {
  let reason
  try {
    const res = await ElMessageBox.prompt('红冲会把货再出库一次，并作废红字应收。', `红冲退货单 ${row.docNo}`, {
      inputValidator: (v) => (v && v.trim() ? true : '请填写原因'),
      type: 'warning'
    })
    reason = res.value.trim()
  } catch {
    return
  }
  await salReturnApi.reverse(row.id, reason)
  ElMessage.success('已红冲')
  load()
}
async function openDetail(row) {
  detail.value = await salReturnApi.detail(row.id)
  detailVisible.value = true
}


async function confirmCancel(row) {
  try {
    await ElMessageBox.confirm(`作废退货单 ${row.docNo}？作废后原出库单恢复可退数量`, '作废确认', {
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
  if (row.status === 'DRAFT') {
    primary = { label: '确认退货', onClick: () => confirm(row) }
    more.push({ key: 'cancel', label: '作废', danger: true, onClick: () => confirmCancel(row) })
  } else if (row.status === 'CONFIRMED' && can('sal:reverse')) {
    primary = { label: '红冲', type: 'warning', onClick: () => reverse(row) }
  }
  more.push({ key: 'detail', label: '明细', onClick: () => openDetail(row) })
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