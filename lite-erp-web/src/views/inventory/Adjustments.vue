<template>
  <div class="page">
    <div class="page-toolbar">
      <el-input v-model="query.keyword" placeholder="单号 / 原因 / 仓库" clearable style="width: 220px"
        @keyup.enter="reload" @clear="reload" />
      <el-select v-model="query.adjustType" placeholder="全部类型" clearable style="width: 130px" @change="reload">
        <el-option label="盘盈" value="PROFIT" />
        <el-option label="盘亏" value="LOSS" />
      </el-select>
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 130px" @change="reload">
        <el-option label="草稿" value="DRAFT" />
        <el-option label="已过账" value="CONFIRMED" />
        <el-option label="已红冲" value="REVERSED" />
        <el-option label="已作废" value="CANCELLED" />
      </el-select>
      <el-button @click="reload">查询</el-button>
      <div class="spacer"></div>
      <el-button v-if="can('inv:adjust')" type="primary" @click="openCreate">
        <el-icon><Plus /></el-icon>新建调整单
      </el-button>
    </div>

    <el-alert type="info" :closable="false" style="margin-bottom: 12px">
      盘盈按指定单价入账（不填则取物料参考进价）；盘亏的单价不可手填，过账时按当前移动加权均价结转。
      一张单只走一个方向，盘点同时有盈有亏请开两张单。
    </el-alert>

    <div class="card">
      <el-table :data="rows" v-loading="loading" stripe border>
        <el-table-column prop="docNo" label="单号" width="180" />
        <el-table-column label="类型" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="row.adjustType === 'PROFIT' ? 'success' : 'danger'" size="small">
              {{ row.adjustType === 'PROFIT' ? '盘盈' : '盘亏' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="warehouseName" label="仓库" width="110" />
        <el-table-column prop="adjustDate" label="调整日期" width="120" />
        <el-table-column prop="totalQty" label="数量" width="100" align="right">
          <template #default="{ row }">{{ num(row.totalQty) }}</template>
        </el-table-column>
        <el-table-column prop="totalAmount" label="金额" width="120" align="right">
          <template #default="{ row }">{{ money(row.totalAmount) }}</template>
        </el-table-column>
        <el-table-column prop="reason" label="原因" min-width="180" show-overflow-tooltip />
        <el-table-column label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.status === 'DRAFT' && can('inv:adjust')" link type="primary" @click="doConfirm(row)">确认过账</el-button>
            <el-button v-if="row.status === 'DRAFT' && can('inv:adjust')" link type="danger" @click="doCancel(row)">作废</el-button>
            <el-button v-if="row.status === 'CONFIRMED' && can('inv:adjust')" link type="warning" @click="doReverse(row)">红冲</el-button>
            <el-button link type="info" @click="openDetail(row)">明细</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination class="pager" layout="total, sizes, prev, pager, next" :total="total"
        :current-page="query.page" :page-size="query.size" :page-sizes="[20, 50, 100]"
        @size-change="(s) => { query.size = s; query.page = 1; load() }"
        @current-change="(p) => { query.page = p; load() }" />
    </div>

    <el-dialog v-model="formVisible" title="新建库存调整单" width="860px">
      <el-form label-width="88px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="调整类型">
              <el-radio-group v-model="form.adjustType" @change="onTypeChange">
                <el-radio-button value="PROFIT">盘盈（入库）</el-radio-button>
                <el-radio-button value="LOSS">盘亏（出库）</el-radio-button>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="仓库">
              <el-select v-model="form.warehouseId" placeholder="选择仓库" style="width: 100%">
                <el-option v-for="w in warehouses" :key="w.id" :label="w.name" :value="w.id" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="调整日期">
              <el-date-picker v-model="form.adjustDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="原因">
              <el-input v-model="form.reason" placeholder="如：2026 年 11 月盘点差异 / 包装破损报废" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>

      <el-table :data="form.items" border size="small">
        <el-table-column label="物料" min-width="220">
          <template #default="{ row }">
            <el-select v-model="row.materialId" filterable placeholder="选择物料" style="width: 100%"
              @change="(id) => onMaterialChange(row, id)">
              <el-option v-for="m in materials" :key="m.id" :label="`${m.code} ${m.name}`" :value="m.id" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="数量" width="140">
          <template #default="{ row }">
            <el-input-number v-model="row.qty" :min="0.001" :precision="3" :controls="false" style="width: 100%" />
          </template>
        </el-table-column>
        <el-table-column label="单价" width="150">
          <template #default="{ row }">
            <el-input-number v-model="row.price" :min="0" :precision="2" :controls="false"
              :disabled="form.adjustType === 'LOSS'" :placeholder="form.adjustType === 'LOSS' ? '按均价' : '0.00'"
              style="width: 100%" />
          </template>
        </el-table-column>
        <el-table-column label="金额" width="120" align="right">
          <template #default="{ row }">{{ money((row.qty || 0) * (row.price || 0)) }}</template>
        </el-table-column>
        <el-table-column width="70" align="center">
          <template #default="{ $index }">
            <el-button link type="danger" :disabled="form.items.length <= 1"
              @click="form.items.splice($index, 1)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-button text type="primary" style="margin-top: 8px" @click="addRow">+ 添加明细行</el-button>

      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存草稿</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="detailVisible" title="调整单明细" width="720px">
      <el-descriptions v-if="detail" :column="3" border size="small" style="margin-bottom: 12px">
        <el-descriptions-item label="单号">{{ detail.adjustment.docNo }}</el-descriptions-item>
        <el-descriptions-item label="类型">
          {{ detail.adjustment.adjustType === 'PROFIT' ? '盘盈' : '盘亏' }}
        </el-descriptions-item>
        <el-descriptions-item label="仓库">{{ detail.adjustment.warehouseName }}</el-descriptions-item>
        <el-descriptions-item label="日期">{{ detail.adjustment.adjustDate }}</el-descriptions-item>
        <el-descriptions-item label="原因" :span="2">{{ detail.adjustment.reason }}</el-descriptions-item>
        <el-descriptions-item v-if="detail.adjustment.reverseReason" label="红冲原因" :span="3">
          {{ detail.adjustment.reverseReason }}
        </el-descriptions-item>
      </el-descriptions>
      <el-table :data="detail?.items || []" border size="small">
        <el-table-column prop="materialCode" label="编码" width="110" />
        <el-table-column prop="materialName" label="物料" min-width="160" />
        <el-table-column prop="qty" label="数量" width="100" align="right">
          <template #default="{ row }">{{ num(row.qty) }}</template>
        </el-table-column>
        <el-table-column prop="price" label="单价" width="100" align="right">
          <template #default="{ row }">{{ num(row.price) }}</template>
        </el-table-column>
        <el-table-column prop="amount" label="金额" width="120" align="right">
          <template #default="{ row }">{{ money(row.amount) }}</template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adjustmentApi, materialApi, warehouseApi } from '../../api'
import { useUserStore } from '../../stores/user'

const userStore = useUserStore()
const can = (code) => userStore.can(code)

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ page: 1, size: 20, keyword: '', adjustType: '', status: '' })

const materials = ref([])
const warehouses = ref([])

const formVisible = ref(false)
const saving = ref(false)
const form = reactive({ adjustType: 'PROFIT', warehouseId: null, adjustDate: today(), reason: '', items: [] })

const detailVisible = ref(false)
const detail = ref(null)

function today() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}
function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
function num(v) {
  return Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 4 })
}
function statusText(s) {
  return { DRAFT: '草稿', CONFIRMED: '已过账', REVERSED: '已红冲', CANCELLED: '已作废' }[s] || s
}
function statusType(s) {
  return { DRAFT: 'info', CONFIRMED: 'success', REVERSED: 'warning', CANCELLED: 'danger' }[s] || ''
}

async function load() {
  loading.value = true
  try {
    const data = await adjustmentApi.page({ ...query })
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

function emptyRow() {
  return { materialId: null, qty: 1, price: null }
}

function addRow() {
  form.items.push(emptyRow())
}

function onTypeChange() {
  // 切换成盘亏时清空手填单价，避免留下一个用不上的数字误导用户
  if (form.adjustType === 'LOSS') {
    form.items.forEach((r) => { r.price = null })
  }
}

function onMaterialChange(row, id) {
  const m = materials.value.find((x) => x.id === id)
  if (m && form.adjustType === 'PROFIT' && (row.price === null || row.price === undefined)) {
    row.price = m.purchasePrice ? Number(m.purchasePrice) : null
  }
}

function openCreate() {
  form.adjustType = 'PROFIT'
  form.warehouseId = warehouses.value[0]?.id || null
  form.adjustDate = today()
  form.reason = ''
  form.items = [emptyRow()]
  formVisible.value = true
}

async function submit() {
  if (!form.warehouseId) return ElMessage.warning('请选择仓库')
  if (!form.reason.trim()) return ElMessage.warning('请填写调整原因')
  const bad = form.items.find((r) => !r.materialId || !r.qty || Number(r.qty) <= 0)
  if (bad) return ElMessage.warning('每一行都要选物料并填写大于 0 的数量')

  saving.value = true
  try {
    await adjustmentApi.create({
      adjustType: form.adjustType,
      warehouseId: form.warehouseId,
      adjustDate: form.adjustDate,
      reason: form.reason.trim(),
      items: form.items.map((r) => ({
        materialId: r.materialId,
        qty: Number(r.qty),
        price: form.adjustType === 'PROFIT' && r.price !== null ? Number(r.price) : null
      }))
    })
    ElMessage.success('已保存草稿，确认过账后才影响库存')
    formVisible.value = false
    reload()
  } finally {
    saving.value = false
  }
}

async function doConfirm(row) {
  try {
    await ElMessageBox.confirm(
      `确认后立即按明细${row.adjustType === 'PROFIT' ? '增加' : '扣减'}库存并重算平均成本，不可直接修改。`,
      `确认过账 ${row.docNo}`,
      { confirmButtonText: '确认过账', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  await adjustmentApi.confirm(row.id)
  ElMessage.success('已过账，库存已更新')
  load()
}

async function doCancel(row) {
  try {
    await ElMessageBox.confirm('作废后该草稿不可再用，需要重新建单。', `作废 ${row.docNo}`, {
      confirmButtonText: '作废', cancelButtonText: '取消', type: 'warning'
    })
  } catch {
    return
  }
  await adjustmentApi.cancel(row.id)
  ElMessage.success('已作废')
  load()
}

async function doReverse(row) {
  let reason
  try {
    const res = await ElMessageBox.prompt(
      '红冲会反向动一次库存：盘盈红冲按当前均价出库，盘亏红冲按原结转成本入库。',
      `红冲 ${row.docNo}`,
      {
        inputPlaceholder: '如：盘点数错了',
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
  await adjustmentApi.reverse(row.id, reason)
  ElMessage.success('已红冲，库存已冲回')
  load()
}

async function openDetail(row) {
  detail.value = await adjustmentApi.detail(row.id)
  detailVisible.value = true
}

onMounted(async () => {
  materials.value = await materialApi.list()
  warehouses.value = await warehouseApi.list()
  load()
})
</script>

<style scoped>
.pager {
  margin-top: 14px;
  justify-content: flex-end;
  display: flex;
}
</style>