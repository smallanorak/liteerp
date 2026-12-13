<template>
  <div class="page">
    <div class="page-toolbar">
      <strong>经营看板</strong>
      <span class="muted">数据范围：当前租户 · 实时</span>
      <div class="spacer"></div>
      <el-button @click="load" :loading="loading"><el-icon><Refresh /></el-icon>刷新</el-button>
    </div>

    <div class="stat-grid hero" style="margin-bottom: 12px">
      <div class="stat-card">
        <div class="label"><i class="stat-dot"></i>本月采购额</div>
        <div class="value">{{ money(summary.purchaseMonth) }}</div>
        <div class="delta" :class="deltaClass(summary.purchaseMonth, summary.purchasePrevMonth)">
          {{ deltaText(summary.purchaseMonth, summary.purchasePrevMonth) }}
        </div>
      </div>
      <div class="stat-card">
        <div class="label"><i class="stat-dot green"></i>本月销售额</div>
        <div class="value">{{ money(summary.salesMonth) }}</div>
        <div class="delta" :class="deltaClass(summary.salesMonth, summary.salesPrevMonth)">
          {{ deltaText(summary.salesMonth, summary.salesPrevMonth) }}
        </div>
      </div>
      <div class="stat-card">
        <div class="label"><i class="stat-dot purple"></i>库存金额</div>
        <div class="value">{{ money(summary.stockAmount) }}</div>
        <div class="delta flat">当前时点</div>
      </div>
      <div class="stat-card risk" :class="{ ok: !summary.warningCount }" @click="$router.push('/inv/stocks')">
        <div class="label"><i class="stat-dot"></i>低库存物料</div>
        <div class="value">{{ summary.warningCount || 0 }}</div>
        <div class="delta" :class="summary.warningCount ? 'down' : 'up'">
          {{ summary.warningCount ? '需要补货' : '库存健康' }}
        </div>
      </div>
    </div>

    <div class="stat-grid" style="margin-bottom: 14px">
      <div class="stat-card compact">
        <div class="label">应收未收</div>
        <div class="value">{{ money(summary.receivable) }}</div>
      </div>
      <div class="stat-card compact">
        <div class="label">应付未付</div>
        <div class="value">{{ money(summary.payable) }}</div>
      </div>
      <div class="stat-card compact">
        <div class="label">库存总量</div>
        <div class="value">{{ num(summary.stockQty) }}</div>
      </div>
      <div class="stat-card compact">
        <div class="label">在管物料</div>
        <div class="value">{{ summary.materialCount || 0 }}</div>
      </div>
    </div>

    <div class="card">
      <div class="card-title">
        <strong>低库存预警</strong>
        <span class="muted" style="margin-left: 8px">按缺口从大到小</span>
      </div>
      <el-table :data="warnings" size="default" stripe border style="margin-top: 10px">
        <el-table-column prop="materialCode" label="物料编码" width="130" />
        <el-table-column prop="materialName" label="物料" min-width="180" />
        <el-table-column prop="warehouseName" label="仓库" width="120" />
        <el-table-column prop="qty" label="现存" width="110" align="right">
          <template #default="{ row }">{{ num(row.qty) }}</template>
        </el-table-column>
        <el-table-column prop="safetyStock" label="安全库存" width="120" align="right">
          <template #default="{ row }">{{ num(row.safetyStock) }}</template>
        </el-table-column>
        <el-table-column label="缺口" width="120" align="right">
          <template #default="{ row }">
            <span style="color: #e6533c; font-weight: 600">
              {{ num(Number(row.safetyStock) - Number(row.qty)) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="120" align="center">
          <template #default>
            <el-button link type="primary" @click="$router.push('/pur/orders')">去采购</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!warnings.length" description="暂无库存预警，库存健康" :image-size="80" />
    </div>

    <div class="card" style="margin-top: 14px">
      <div class="card-title"><strong>快捷入口</strong></div>
      <div class="quick">
        <el-button @click="$router.push('/pur/orders')">新建采购订单</el-button>
        <el-button @click="$router.push('/sal/orders')">新建销售订单</el-button>
        <el-button @click="$router.push('/inv/stocks')">查看库存</el-button>
        <el-button @click="$router.push('/fin/arap')">应收应付</el-button>
        <el-button @click="$router.push('/md/materials')">物料档案</el-button>
      </div>
    </div>

    <SetupWizard ref="wizard" />
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { inventoryApi } from '../api'
import SetupWizard from '../components/SetupWizard.vue'

const wizard = ref()

const summary = ref({})
const warnings = ref([])
const loading = ref(false)

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
function num(v) {
  return Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 4 })
}

/** 环比：本月整月 vs 上月整月，口径见 METRICS.md */
function deltaText(cur, prev) {
  const c = Number(cur || 0)
  const p = Number(prev || 0)
  if (!p && !c) return '与上月持平'
  if (!p) return '上月无成交'
  const rate = ((c - p) / p) * 100
  if (Math.abs(rate) < 0.05) return '与上月持平'
  return `较上月 ${rate > 0 ? '+' : ''}${rate.toFixed(1)}%`
}
function deltaClass(cur, prev) {
  const c = Number(cur || 0)
  const p = Number(prev || 0)
  if (!p || Math.abs((c - p) / p) < 0.0005) return 'flat'
  return c > p ? 'up' : 'down'
}

async function load() {
  loading.value = true
  try {
    summary.value = await inventoryApi.summary()
    warnings.value = await inventoryApi.warning()
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  await load()
  // 新装的库先别让人对着八个 0 发呆，引导一次就好
  wizard.value?.maybeShow()
})
</script>

<style scoped>
.card-title {
  margin-bottom: 4px;
}
.quick {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}
.quick .el-button {
  margin-left: 0;
}
.stat-card.risk {
  cursor: pointer;
  transition: box-shadow 0.15s;
}
.stat-card.risk:hover {
  box-shadow: var(--lite-shadow-sm);
}
</style>