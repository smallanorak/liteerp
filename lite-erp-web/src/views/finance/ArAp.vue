<template>
  <div class="page">
    <div class="page-toolbar">
      <el-radio-group v-model="type" @change="onTypeChange">
        <el-radio-button label="AR">应收（客户欠我）</el-radio-button>
        <el-radio-button label="AP">应付（我欠供应商）</el-radio-button>
      </el-radio-group>
      <el-input v-model="query.keyword" placeholder="单号 / 往来单位" clearable style="width: 220px"
        @keyup.enter="reload" @clear="reload" />
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 140px" @change="reload">
        <el-option label="未结" value="OPEN" />
        <el-option label="部分核销" value="PARTIAL" />
        <el-option label="已结清" value="SETTLED" />
      </el-select>
      <el-button @click="reload">查询</el-button>
      <ColumnSetting :prefs="colPrefs" />
      <div class="spacer"></div>
      <el-button v-if="can('fin:opening')" @click="pickImport">期初挂账导入</el-button>
      <el-button text @click="downloadTpl">下载模板</el-button>
      <input ref="fileInput" type="file" accept=".xlsx" hidden @change="onImport" />
    </div>

    <div class="aging-grid" v-if="agingRows.length">
      <div class="aging-card" v-for="a in agingRows" :key="a.label">
        <div class="label">{{ a.label }}</div>
        <div class="value">{{ money(a.balance) }}</div>
      </div>
    </div>

    <div class="stat-grid" style="margin-bottom: 14px">
      <div class="stat-card">
        <div class="label">{{ type === 'AR' ? '应收总额' : '应付总额' }}</div>
        <div class="value">{{ money(totalAmount) }}</div>
      </div>
      <div class="stat-card">
        <div class="label">已核销</div>
        <div class="value">{{ money(settledAmount) }}</div>
      </div>
      <div class="stat-card warn">
        <div class="label">未结余额</div>
        <div class="value">{{ money(balanceAmount) }}</div>
      </div>
    </div>

    <div class="card">
      <el-table :data="rows" v-loading="loading" @sort-change="onSortChange" stripe border>
        <el-table-column v-if="colPrefs.showCol('台账单号')" prop="docNo" label="台账单号" width="170" sortable="custom" />
        <el-table-column v-if="colPrefs.showCol('往来单位')" prop="partnerName" label="往来单位" min-width="180" show-overflow-tooltip />
        <el-table-column v-if="colPrefs.showCol('来源单据')" prop="sourceNo" label="来源单据" width="170" />
        <el-table-column v-if="colPrefs.showCol('业务日期')" prop="bizDate" label="业务日期" width="115" sortable="custom" />
        <el-table-column v-if="colPrefs.showCol('金额')" prop="amount" sortable="custom" label="金额" width="120" align="right">
          <template #default="{ row }">{{ money(row.amount) }}</template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('已核销')" prop="settledAmount" label="已核销" width="120" align="right">
          <template #default="{ row }">{{ money(row.settledAmount) }}</template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('未结余额')" prop="balance" label="未结余额" width="120" align="right" sortable="custom">
          <template #default="{ row }">
            <strong>{{ money(row.balance) }}</strong>
          </template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('状态')" label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="170" fixed="right" align="center">
          <template #default="{ row }">
            <el-button v-if="row.status !== 'SETTLED' && can('fin:settle')" link type="primary" @click="openSettle(row)">
              {{ type === 'AR' ? '收款' : '付款' }}
            </el-button>
            <el-button link type="primary" @click="printStatement(row)">对账单</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination class="pager" layout="total, sizes, prev, pager, next" :total="total"
        :current-page="query.page" :page-size="query.size" :page-sizes="[20, 50, 100]"
        @size-change="(s) => { query.size = s; query.page = 1; load() }"
        @current-change="(p) => { query.page = p; load() }" />
    </div>

    <el-dialog v-model="settleVisible" :title="type === 'AR' ? '登记收款' : '登记付款'" width="520px">
      <el-descriptions :column="1" border size="small" style="margin-bottom: 16px">
        <el-descriptions-item label="往来单位">{{ current?.partnerName }}</el-descriptions-item>
        <el-descriptions-item label="来源单据">{{ current?.sourceNo }}</el-descriptions-item>
        <el-descriptions-item label="未结余额">{{ money(current?.balance) }}</el-descriptions-item>
      </el-descriptions>
      <el-form label-width="90px">
        <el-form-item label="本次金额" required>
          <el-input-number v-model="settleForm.amount" :min="0.01" :max="Number(current?.balance || 0)"
            :precision="2" style="width: 100%" />
        </el-form-item>
        <el-form-item label="结算方式">
          <el-select v-model="settleForm.method" style="width: 100%">
            <el-option label="银行转账" value="BANK" />
            <el-option label="现金" value="CASH" />
            <el-option label="其他" value="OTHER" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="settleForm.remark" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="settleVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitSettle">确认{{ type === 'AR' ? '收款' : '付款' }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import ColumnSetting from '../../components/ColumnSetting.vue'
import { useColumnPrefs } from '../../composables/useColumnPrefs'

const colPrefs = useColumnPrefs('fin-arap', ['台账单号', '往来单位', '来源单据', '业务日期', '金额', '已核销', '未结余额', '状态'])
import { createSortChange } from '../../composables/useTableSort'
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { financeApi } from '../../api'
import { useUserStore } from '../../stores/user'

const userStore = useUserStore()
const can = (code) => userStore.can(code)

const type = ref('AR')
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const saving = ref(false)
const query = reactive({ page: 1, size: 20, keyword: '', status: '' })

const onSortChange = createSortChange(query, load)

const settleVisible = ref(false)
const current = ref(null)
const settleForm = reactive({ amount: 0, method: 'BANK', remark: '' })

const totalAmount = computed(() => rows.value.reduce((s, r) => s + Number(r.amount || 0), 0))
const settledAmount = computed(() => rows.value.reduce((s, r) => s + Number(r.settledAmount || 0), 0))
const balanceAmount = computed(() => rows.value.reduce((s, r) => s + Number(r.balance || 0), 0))

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
function statusText(s) {
  return { OPEN: '未结', PARTIAL: '部分核销', SETTLED: '已结清' }[s] || s
}
function statusType(s) {
  return { OPEN: 'warning', PARTIAL: 'primary', SETTLED: 'success' }[s] || ''
}

async function load() {
  loading.value = true
  try {
    const data = await financeApi.arap({ ...query, type: type.value })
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

function onTypeChange() {
  query.status = ''
  reload()
}

const agingRows = ref([])
const fileInput = ref()

async function loadAging() {
  try {
    agingRows.value = await financeApi.aging(type.value)
  } catch (e) {
    agingRows.value = []
  }
}

function pickImport() {
  fileInput.value.click()
}

async function onImport(e) {
  const file = e.target.files[0]
  if (!file) return
  try {
    const res = await financeApi.openingImport(type.value, file)
    if (res.committed) {
      ElMessage.success(`导入成功 ${res.success} 行`)
    } else {
      ElMessage.error(`校验未通过：${res.failed} 行被拒绝，请按行号原因修改后重试`)
    }
    load()
  } finally {
    e.target.value = ''
  }
}

async function downloadTpl() {
  const blob = await financeApi.openingTemplate(type.value)
  const url = URL.createObjectURL(new Blob([blob]))
  const a = document.createElement('a')
  a.href = url
  a.download = `期初${type.value === 'AR' ? '应收' : '应付'}导入模板.xlsx`
  a.click()
  URL.revokeObjectURL(url)
}

function openSettle(row) {
  current.value = row
  settleForm.amount = Number(row.balance)
  settleForm.method = 'BANK'
  settleForm.remark = ''
  settleVisible.value = true
}

/** 对账单按"往来单位"出，不是按单条台账出——所以要带 partnerId 而不是行 id */
function printStatement(row) {
  if (!row.partnerId) {
    return ElMessage.warning('该台账没有关联往来单位，无法生成对账单')
  }
  const url = `${location.origin}${location.pathname}#/print/statement/${row.partnerId}?type=${type.value}`
  window.open(url, '_blank')
}

async function submitSettle() {
  if (!settleForm.amount || settleForm.amount <= 0) return ElMessage.warning('请输入金额')
  saving.value = true
  try {
    await financeApi.settle({
      type: type.value === 'AR' ? 'RECEIPT' : 'PAYMENT',
      partnerType: type.value === 'AR' ? 'CUSTOMER' : 'SUPPLIER',
      partnerId: current.value.partnerId,
      method: settleForm.method,
      remark: settleForm.remark,
      items: [{ arApId: current.value.id, amount: settleForm.amount }]
    })
    ElMessage.success('核销成功')
    settleVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.pager {
  margin-top: 14px;
  justify-content: flex-end;
  display: flex;
}

.spacer {
  flex: 1;
}

.aging-grid {
  display: flex;
  gap: 12px;
  margin-bottom: 14px;
}

.aging-card {
  background: var(--lite-surface);
  border: 1px solid var(--lite-border);
  border-radius: 10px;
  padding: 12px 16px;
  flex: 1;
}

.aging-card .label {
  font-size: 12px;
  color: var(--lite-text-muted);
}

.aging-card .value {
  font-size: 18px;
  font-weight: 600;
  margin-top: 4px;
  color: var(--lite-text);
}
</style>