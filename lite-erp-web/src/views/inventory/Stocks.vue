<template>
  <div class="page">
    <div class="page-toolbar">
      <el-input v-model="query.keyword" placeholder="物料编码 / 名称" clearable style="width: 220px"
        @keyup.enter="reload" @clear="reload" />
      <el-select v-model="query.warehouseId" placeholder="全部仓库" clearable style="width: 160px" @change="reload">
        <el-option v-for="w in warehouses" :key="w.id" :label="w.name" :value="w.id" />
      </el-select>
      <el-checkbox v-model="query.onlyPositive" @change="reload">只看有库存</el-checkbox>
      <el-button @click="reload">查询</el-button>
      <ColumnSetting :prefs="colPrefs" />
      <div class="spacer"></div>
      <el-button text @click="downloadInitTpl">
        <el-icon><Download /></el-icon>期初模板
      </el-button>
      <el-button @click="exportExcel">
        <el-icon><Download /></el-icon>导出 Excel
      </el-button>
      <el-upload
        :show-file-list="false"
        :before-upload="importInit"
        accept=".xlsx"
        class="inline-upload"
      >
        <el-button :loading="importing">
          <el-icon><Upload /></el-icon>期初建账导入
        </el-button>
      </el-upload>
      <el-tag type="danger" effect="plain">低库存预警 {{ warnings.length }} 项</el-tag>
    </div>

    <el-alert v-if="warnings.length" type="warning" :closable="false" style="margin-bottom: 12px">
      <template #title>
        <span v-for="(w, i) in warnings.slice(0, 5)" :key="w.materialId" style="margin-right: 14px">
          {{ w.materialName }}（{{ w.warehouseName }}）现存 {{ w.qty }} / 安全 {{ w.safetyStock }}
          <span v-if="i === Math.min(warnings.length, 5) - 1"></span>
        </span>
        <span v-if="warnings.length > 5" class="muted">等 {{ warnings.length }} 项</span>
      </template>
    </el-alert>

    <div class="card">
      <el-table :data="rows" v-loading="loading" stripe border>
        <el-table-column v-if="colPrefs.showCol('仓库')" prop="warehouseName" label="仓库" width="110" />
        <el-table-column v-if="colPrefs.showCol('物料编码')" prop="materialCode" label="物料编码" width="120" />
        <el-table-column v-if="colPrefs.showCol('物料名称')" prop="materialName" label="物料名称" min-width="170" />
        <el-table-column v-if="colPrefs.showCol('单位')" prop="unitName" label="单位" width="70" />
        <el-table-column v-if="colPrefs.showCol('现存量')" prop="qty" label="现存量" width="110" align="right">
          <template #default="{ row }">
            <span :style="{ color: row.warning ? '#e6533c' : 'inherit', fontWeight: row.warning ? 600 : 400 }">
              {{ num(row.qty) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('安全库存')" prop="safetyStock" label="安全库存" width="110" align="right">
          <template #default="{ row }">{{ num(row.safetyStock) }}</template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('平均成本')" prop="avgCost" label="平均成本" width="110" align="right">
          <template #default="{ row }">{{ money(row.avgCost) }}</template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('库存金额')" prop="amount" label="库存金额" width="130" align="right">
          <template #default="{ row }">{{ money(row.amount) }}</template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('状态')" label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="row.warning ? 'danger' : 'success'" size="small">
              {{ row.warning ? '低于安全库存' : '正常' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="colPrefs.showCol('最近变动')" prop="lastTxnAt" label="最近变动" width="160" />
      </el-table>

      <el-pagination class="pager" layout="total, sizes, prev, pager, next" :total="total"
        :current-page="query.page" :page-size="query.size" :page-sizes="[20, 50, 100]"
        @size-change="(s) => { query.size = s; query.page = 1; load() }"
        @current-change="(p) => { query.page = p; load() }" />
    </div>
  </div>
</template>

<script setup>
import ColumnSetting from '../../components/ColumnSetting.vue'
import { useColumnPrefs } from '../../composables/useColumnPrefs'

const colPrefs = useColumnPrefs('inv-stocks', ['仓库', '物料编码', '物料名称', '单位', '现存量', '安全库存', '平均成本', '库存金额', '状态', '最近变动'])
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { inventoryApi, warehouseApi, exportApi } from '../../api'

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const warnings = ref([])
const warehouses = ref([])
const query = reactive({ page: 1, size: 20, keyword: '', warehouseId: null, onlyPositive: true })

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
function num(v) {
  return Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 4 })
}

async function load() {
  loading.value = true
  try {
    const data = await inventoryApi.stocks({ ...query })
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

onMounted(async () => {
  warehouses.value = await warehouseApi.list()
  warnings.value = await inventoryApi.warning()
  load()
})

// ---------- 期初建账导入 ----------

const importing = ref(false)

async function exportExcel() {
  await exportApi.stocks({
    keyword: query.keyword,
    warehouseId: query.warehouseId,
    onlyPositive: query.onlyPositive
  })
  ElMessage.success('已开始下载')
}

function escapeHtml(text) {
  return String(text ?? '').replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  })[c])
}

async function downloadInitTpl() {
  const blob = await inventoryApi.downloadInitTemplate()
  const url = URL.createObjectURL(new Blob([blob]))
  const link = document.createElement('a')
  link.href = url
  link.download = '期初库存导入模板.xlsx'
  link.click()
  URL.revokeObjectURL(url)
}

async function importInit(file) {
  importing.value = true
  try {
    const res = await inventoryApi.importInitStock(file)
    if (res.committed) {
      ElMessage.success(`期初建账成功 ${res.success} 条，库存金额已按成本价入账`)
      warnings.value = await inventoryApi.warning()
      reload()
    } else {
      const list = res.errors
        .map((e) => `<li>第 ${e.rowNo} 行：${escapeHtml(e.message)}</li>`)
        .join('')
      ElMessageBox.alert(
        `<div class="import-error">
           <p>共 ${res.failed} 行有问题，<b>本次未写入任何数据</b>。</p>
           <ul>${list}</ul>
         </div>`,
        '期初导入被拒绝',
        {
          dangerouslyUseHTMLString: true,
          confirmButtonText: '知道了',
          customStyle: { maxWidth: '560px' }
        }
      )
    }
  } finally {
    importing.value = false
  }
  return false
}
</script>

<style scoped>
.pager {
  margin-top: 14px;
  justify-content: flex-end;
  display: flex;
}
.inline-upload {
  display: inline-block;
  margin: 0 12px;
}
</style>

<style>
.import-error ul {
  margin: 8px 0 0;
  padding-left: 18px;
  max-height: 320px;
  overflow: auto;
  color: #d14343;
  line-height: 1.7;
}
</style>