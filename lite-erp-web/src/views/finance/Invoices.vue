<template>
  <div class="page">
    <div class="page-toolbar">
      <el-radio-group v-model="tab" @change="onTab">
        <el-radio-button label="invoices">发票台账</el-radio-button>
        <el-radio-button label="diff">差异清单</el-radio-button>
      </el-radio-group>
      <el-input v-if="tab === 'invoices'" v-model="query.keyword" placeholder="票号 / 往来单位" clearable
        style="width: 220px; margin-left: 12px" @keyup.enter="reload" @clear="reload" />
      <ColumnSetting :prefs="colPrefs" />
      <div class="spacer"></div>
      <el-button v-if="tab === 'invoices'" type="primary" :disabled="!can('fin:invoice')" @click="openCreate">
        登记发票
      </el-button>
    </div>

    <template v-if="tab === 'invoices'">
      <div class="card">
        <el-table :data="rows" v-loading="loading" stripe border>
          <el-table-column v-if="colPrefs.showCol('发票号码')" prop="invoiceNo" label="发票号码" width="150" />
          <el-table-column v-if="colPrefs.showCol('方向')" label="方向" width="90" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.direction === 'IN' ? 'success' : 'warning'">
                {{ row.direction === 'IN' ? '进项' : '销项' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column v-if="colPrefs.showCol('往来单位')" prop="partnerName" label="往来单位" min-width="160" show-overflow-tooltip />
          <el-table-column v-if="colPrefs.showCol('开票日期')" prop="invoiceDate" label="开票日期" width="115" />
          <el-table-column v-if="colPrefs.showCol('不含税')" prop="amountExTax" label="不含税" width="120" align="right">
            <template #default="{ row }">{{ money(row.amountExTax) }}</template>
          </el-table-column>
          <el-table-column v-if="colPrefs.showCol('税额')" prop="taxAmount" label="税额" width="110" align="right">
            <template #default="{ row }">{{ money(row.taxAmount) }}</template>
          </el-table-column>
          <el-table-column v-if="colPrefs.showCol('价税合计')" prop="totalAmount" label="价税合计" width="130" align="right">
            <template #default="{ row }">{{ money(row.totalAmount) }}</template>
          </el-table-column>
          <el-table-column v-if="colPrefs.showCol('勾稽状态')" label="勾稽状态" width="110" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="matchType(row.status)">{{ matchText(row.status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="200" fixed="right">
            <template #default="{ row }">
              <el-button v-if="can('fin:invoice')" link type="primary" @click="openMatch(row)">勾稽单据</el-button>
              <el-button link type="info" @click="openDetail(row)">明细</el-button>
              <el-button v-if="row.status === 'UNMATCHED'" link type="danger" @click="remove(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-pagination class="pager" layout="total, sizes, prev, pager, next" :total="total"
          :current-page="query.page" :page-size="query.size"
          @current-change="(p) => { query.page = p; load() }" />
      </div>
    </template>

    <template v-else>
      <div class="card">
        <el-alert type="info" :closable="false" show-icon
          title="四流合一自检：货已到票未到、票已到货未到，都会在这里露出来" />
        <el-row :gutter="16" style="margin-top: 14px">
          <el-col :span="8">
            <div class="metric">
              <div class="metric-label">已入库未开票</div>
              <div class="metric-value">{{ diff.unbilledReceipts?.length || 0 }} 张</div>
            </div>
          </el-col>
          <el-col :span="8">
            <div class="metric">
              <div class="metric-label">已出库未开票</div>
              <div class="metric-value">{{ diff.unbilledShipments?.length || 0 }} 张</div>
            </div>
          </el-col>
          <el-col :span="8">
            <div class="metric">
              <div class="metric-label">未对单发票</div>
              <div class="metric-value">{{ diff.unmatchedInvoices?.length || 0 }} 张</div>
            </div>
          </el-col>
        </el-row>

        <el-divider content-position="left">已入库未开票</el-divider>
        <el-table :data="diff.unbilledReceipts || []" border size="small" max-height="240">
          <el-table-column prop="docNo" label="入库单" width="180" />
          <el-table-column prop="partnerName" label="供应商" min-width="160" />
          <el-table-column prop="amount" label="金额" width="140" align="right" />
        </el-table>

        <el-divider content-position="left">已出库未开票</el-divider>
        <el-table :data="diff.unbilledShipments || []" border size="small" max-height="240">
          <el-table-column prop="docNo" label="出库单" width="180" />
          <el-table-column prop="partnerName" label="客户" min-width="160" />
          <el-table-column prop="amount" label="金额" width="140" align="right" />
        </el-table>

        <el-divider content-position="left">未对单发票</el-divider>
        <el-table :data="diff.unmatchedInvoices || []" border size="small" max-height="240">
          <el-table-column prop="invoiceNo" label="票号" width="160" />
          <el-table-column prop="partnerName" label="往来单位" min-width="160" />
          <el-table-column prop="totalAmount" label="价税合计" width="130" align="right" />
        </el-table>
      </div>
    </template>

    <el-dialog v-model="formVisible" title="登记发票" width="680px" :close-on-click-modal="false">
      <el-form label-width="100px">
        <el-form-item label="方向" required>
          <el-radio-group v-model="form.direction">
            <el-radio label="IN">进项（采购取得）</el-radio>
            <el-radio label="OUT">销项（销售开出）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="票种">
          <el-select v-model="form.invoiceType" style="width: 200px">
            <el-option label="增值税专用发票" value="SPECIAL" />
            <el-option label="普通发票" value="NORMAL" />
            <el-option label="数电票" value="DIGITAL" />
          </el-select>
        </el-form-item>
        <el-form-item label="发票号码" required>
          <el-input v-model="form.invoiceNo" placeholder="同一票号不可重复登记" />
        </el-form-item>
        <el-form-item label="往来单位">
          <el-select v-model="form.partnerId" filterable clearable placeholder="选择供应商或客户"
            style="width: 100%" @change="onPartnerChange">
            <el-option v-for="p in partners" :key="p.id" :value="p.id" :label="`${p.code} · ${p.name}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="开票日期">
          <el-date-picker v-model="form.invoiceDate" type="date" value-format="YYYY-MM-DD" style="width: 200px" />
        </el-form-item>
        <el-form-item label="不含税金额">
          <el-input-number v-model="form.amountExTax" :min="0" :precision="2" style="width: 200px"
            @change="recalc" />
        </el-form-item>
        <el-form-item label="税率(%)">
          <el-input-number v-model="form.taxRate" :min="0" :max="100" :precision="2" style="width: 200px"
            @change="recalc" />
        </el-form-item>
        <el-form-item label="价税合计">
          <span class="amount">{{ money(form.totalAmount) }}</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="matchVisible" :title="`勾稽发票 ${current?.invoiceNo || ''}`" width="780px">
      <p class="muted">勾稽就是把这笔票挂到具体的入库/出库单上。两边剩余额都会被校验，
        既不会出现"票比货多"，也不会"货比票多"。</p>
      <el-table :data="candidates" border size="small" max-height="330">
        <el-table-column prop="sourceNo" label="单据号" width="180" />
        <el-table-column prop="partnerName" label="往来单位" min-width="150" />
        <el-table-column prop="amount" label="单据金额" width="120" align="right" />
        <el-table-column prop="remainAmount" label="可勾稽余额" width="130" align="right" />
        <el-table-column label="本次勾稽" width="150">
          <template #default="{ row }">
            <el-input-number v-model="row.matchAmount" :min="0" :max="Number(row.remainAmount || 0)"
              :precision="2" :controls="false" style="width: 100%" />
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="matchVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitMatch">提交勾稽</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="detailVisible" title="发票详情" width="760px">
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="票号">{{ invoice?.invoiceNo }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ matchText(invoice?.status) }}</el-descriptions-item>
        <el-descriptions-item label="不含税">{{ money(invoice?.amountExTax) }}</el-descriptions-item>
        <el-descriptions-item label="税额">{{ money(invoice?.taxAmount) }}</el-descriptions-item>
        <el-descriptions-item label="价税合计">{{ money(invoice?.totalAmount) }}</el-descriptions-item>
        <el-descriptions-item label="往来单位">{{ invoice?.partnerName }}</el-descriptions-item>
      </el-descriptions>
      <el-divider content-position="left">勾稽明细</el-divider>
      <el-table :data="links" border size="small">
        <el-table-column prop="sourceNo" label="单据号" width="180" />
        <el-table-column prop="amount" label="勾稽金额" width="130" align="right" />
        <el-table-column label="" width="90">
          <template #default="{ row }">
            <el-button link type="danger" @click="unmatch(row)">取消勾稽</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup>
import ColumnSetting from '../../components/ColumnSetting.vue'
import { useColumnPrefs } from '../../composables/useColumnPrefs'

const colPrefs = useColumnPrefs('fin-invoices', ['发票号码', '方向', '往来单位', '开票日期', '不含税', '税额', '价税合计', '勾稽状态'])
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { invoiceApi, supplierApi, customerApi } from '../../api'
import { useUserStore } from '../../stores/user'

const userStore = useUserStore()
const can = (code) => userStore.can(code)

const tab = ref('invoices')
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ page: 1, size: 20, keyword: '' })
const diff = ref({})

const partners = ref([])
const formVisible = ref(false)
const saving = ref(false)
const form = reactive({
  direction: 'IN', invoiceType: 'SPECIAL', invoiceNo: '', partnerId: null, partnerName: '',
  invoiceDate: today(), amountExTax: 0, taxRate: 13, taxAmount: 0, totalAmount: 0
})

const current = ref(null)
const candidates = ref([])
const matchVisible = ref(false)

const invoice = ref(null)
const links = ref([])
const detailVisible = ref(false)

function today() {
  return new Date().toISOString().slice(0, 10)
}
function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
function matchText(s) {
  return { UNMATCHED: '未勾稽', PARTIAL: '部分勾稽', MATCHED: '已勾稽' }[s] || s || '-'
}
function matchType(s) {
  return { UNMATCHED: 'info', PARTIAL: 'warning', MATCHED: 'success' }[s] || ''
}

async function load() {
  loading.value = true
  try {
    const data = await invoiceApi.page({ ...query })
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
async function onTab() {
  if (tab.value === 'diff') {
    diff.value = await invoiceApi.discrepancies()
  } else {
    load()
  }
}

async function openCreate() {
  Object.assign(form, {
    direction: 'IN', invoiceType: 'SPECIAL', invoiceNo: '', partnerId: null, partnerName: '',
    invoiceDate: today(), amountExTax: 0, taxRate: 13, taxAmount: 0, totalAmount: 0
  })
  formVisible.value = true
  if (!partners.value.length) {
    const [suppliers, customers] = await Promise.all([supplierApi.list(), customerApi.list()])
    partners.value = [...suppliers, ...customers]
  }
}
function onPartnerChange(id) {
  const hit = partners.value.find((p) => p.id === id)
  form.partnerName = hit ? hit.name : ''
}
function recalc() {
  const tax = Number(form.amountExTax || 0) * Number(form.taxRate || 0) / 100
  form.taxAmount = Number(tax.toFixed(2))
  form.totalAmount = Number((Number(form.amountExTax || 0) + form.taxAmount).toFixed(2))
}
async function save() {
  if (!form.invoiceNo) return ElMessage.warning('请填写发票号码')
  recalc()
  saving.value = true
  try {
    await invoiceApi.save({ ...form })
    ElMessage.success('发票已登记')
    formVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

async function openMatch(row) {
  current.value = row
  const list = await invoiceApi.candidates(row.id)
  candidates.value = (list || []).map((c) => ({ ...c, matchAmount: Number(c.remainAmount || 0) }))
  matchVisible.value = true
}
async function submitMatch() {
  const links = candidates.value
    .filter((c) => Number(c.matchAmount) > 0)
    .map((c) => ({
      sourceType: c.sourceType,
      sourceId: c.sourceId,
      sourceNo: c.sourceNo,
      amount: c.matchAmount
    }))
  if (!links.length) return ElMessage.warning('请填写至少一行勾稽金额')
  saving.value = true
  try {
    await invoiceApi.match({ invoiceId: current.value.id, links })
    ElMessage.success('勾稽完成')
    matchVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

async function openDetail(row) {
  const data = await invoiceApi.detail(row.id)
  invoice.value = data.invoice || data
  links.value = data.links || []
  detailVisible.value = true
}
async function unmatch(row) {
  await invoiceApi.unmatch(row.id)
  ElMessage.success('已取消勾稽')
  const data = await invoiceApi.detail(invoice.value.id)
  links.value = data.links || []
  load()
}
async function remove(row) {
  try {
    await ElMessageBox.confirm(`删除发票 ${row.invoiceNo}？`, '确认', { type: 'warning' })
  } catch {
    return
  }
  await invoiceApi.remove(row.id)
  ElMessage.success('已删除')
  load()
}

onMounted(load)
</script>

<style scoped>
.pager {
  margin-top: 14px;
  justify-content: flex-end;
  display: flex;
}
.metric {
  background: #f7f9fc;
  border-radius: 8px;
  padding: 14px 16px;
}
.metric-label {
  color: var(--lite-text-muted);
  font-size: 13px;
}
.metric-value {
  font-size: 22px;
  font-weight: 600;
  margin-top: 4px;
}
.amount {
  font-size: 18px;
  font-weight: 600;
}
</style>