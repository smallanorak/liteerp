<template>
  <el-dialog
    :model-value="modelValue"
    :title="form.id ? '编辑销售订单' : '新建销售订单'"
    width="min(1040px, 92vw)"
    top="5vh"
    class="order-dialog"
    @update:model-value="(v) => emit('update:modelValue', v)"
  >
    <el-form :model="form" label-width="90px">
      <el-row :gutter="16">
        <el-col :span="8">
          <el-form-item label="客户" required>
            <el-select v-model="form.customerId" filterable style="width: 100%" @change="loadCredit">
              <el-option v-for="c in customers" :key="c.id" :label="c.name" :value="c.id" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="8">
          <el-form-item label="发货仓库">
            <el-select v-model="form.warehouseId" style="width: 100%">
              <el-option v-for="w in warehouses" :key="w.id" :label="w.name" :value="w.id" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="8">
          <el-form-item label="下单日期">
            <el-date-picker v-model="form.orderDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
          </el-form-item>
        </el-col>
      </el-row>
      <div v-if="credit && Number(credit.creditLimit) > 0" class="credit-line" :class="{ over: creditOver }">
        授信 {{ money(credit.creditLimit) }} · 已占用 {{ money(credit.outstanding) }} · 本单 {{ money(formTotal) }}
        <template v-if="creditOver">→ 超出 {{ money(creditExcess) }}，确认时需审批放行</template>
        <template v-else>→ 确认后剩余 {{ money(creditRemain) }}</template>
      </div>
      <el-form-item label="备注">
        <el-input v-model="form.remark" />
      </el-form-item>

      <el-table :data="form.items" border size="small" max-height="380" class="items-table">
        <el-table-column label="物料" min-width="220">
          <template #default="{ row }">
            <el-select v-model="row.materialId" filterable remote :remote-method="searchMaterials"
                style="width: 100%" @change="(v) => onMaterialChange(row, v)">
              <el-option v-for="m in materialOptions" :key="m.id" :label="`${m.code} ${m.name}`" :value="m.id" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="单位" width="90">
          <template #default="{ row }">
            <el-select v-model="row.unit" size="small" style="width: 100%" @change="(v) => onUnitChange(row, v)">
              <el-option v-for="u in unitOptions(row)" :key="u" :label="u" :value="u" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="数量" width="124">
          <template #default="{ row, $index }">
            <el-input-number
              v-model="row.qty"
              :min="0.001"
              :precision="3"
              :controls="false"
              style="width: 100%"
              @keyup.enter="addRowIfLast($index)"
              @keydown.ctrl.d.prevent="duplicateRow($index)"
            />
            <div v-if="qtyError(row)" class="field-error">{{ qtyError(row) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="单价" width="150">
          <template #default="{ row, $index }">
            <el-input-number
              v-model="row.price"
              :min="0"
              :precision="2"
              :controls="false"
              style="width: 100%"
              @keyup.enter="addRowIfLast($index)"
              @keydown.ctrl.d.prevent="duplicateRow($index)"
            />
            <div v-if="priceError(row)" class="field-error">{{ priceError(row) }}</div>
            <div v-if="lastDealText(row)" class="last-deal">
              上次 {{ lastDealText(row) }}
              <el-button link type="primary" size="small" @click="applyLastDeal(row)">套用</el-button>
            </div>
            <div v-if="floorPrice(row)" class="muted floor-hint">
              限价 {{ floorInInputUnit(row) }}
            </div>
            <div v-if="belowFloor(row)" class="floor-warn">
              低于最低价 {{ floorInInputUnit(row) }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="折合" width="100" align="right">
          <template #default="{ row }">
            <span class="muted">{{ mainQtyText(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="金额" width="128" align="right" class-name="col-amount">
          <template #default="{ row }">{{ money((row.qty || 0) * (row.price || 0)) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="64" align="center">
          <template #default="{ $index }">
            <el-button link type="danger" @click="form.items.splice($index, 1)">删</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-button class="add-row" @click="form.items.push({ materialId: null, qty: 1, price: 0, unit: '', _rate: 1 })">
        + 添加明细行
      </el-button>
      <div class="total-line">
        <span class="total-label">合计</span>
        <strong class="total-value">¥ {{ money(formTotal) }}</strong>
      </div>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="emit('update:modelValue', false)">取消</el-button>
      <el-button :loading="savingMode === 'draft'" :disabled="saving" @click="saveDraft">保存草稿</el-button>
      <el-button type="primary" :loading="savingMode === 'submit'" :disabled="saving" @click="saveAndSubmit">
        保存并提交
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { salesApi } from '../../../api'
import { submitResultMessage } from '../../../utils/submitResult'
import { useMaterialPool } from '../../../composables/useMaterialPool'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  /** 传 id 为编辑，不传为新建 */
  orderId: { type: [String, Number], default: null },
  customers: { type: Array, default: () => [] },
  warehouses: { type: Array, default: () => [] },
  materials: { type: Array, default: () => [] }
})
const emit = defineEmits(['update:modelValue', 'saved'])

// 物料候选：首屏 200 条 + 关键字远程补齐，避免物料上万时把整表拉进内存
const { pool: materialPool, options: materialOptions, search: searchMaterials, ensure: ensureMaterials } =
  useMaterialPool(computed(() => props.materials))

const emptyForm = () => ({
  id: null,
  customerId: null,
  warehouseId: null,
  orderDate: new Date().toISOString().slice(0, 10),
  remark: '',
  items: []
})

const form = reactive(emptyForm())
const saving = ref(false)
const savingMode = ref('')

const formTotal = computed(() =>
  form.items.reduce((sum, item) => sum + Number(item.qty || 0) * Number(item.price || 0), 0)
)

// ---------- 信用额度与最低售价 ----------
const credit = ref(null)
const creditUsed = computed(() => Number(credit.value?.outstanding || 0) + Number(formTotal.value || 0))
const creditLimit = computed(() => Number(credit.value?.creditLimit || 0))
const creditOver = computed(() => creditLimit.value > 0 && creditUsed.value > creditLimit.value + 0.004)
const creditExcess = computed(() => Math.max(0, creditUsed.value - creditLimit.value))
const creditRemain = computed(() => Math.max(0, creditLimit.value - creditUsed.value))

async function loadCredit() {
  credit.value = null
  if (!form.customerId) return
  try {
    credit.value = await salesApi.customerCredit(form.customerId)
  } catch {
    credit.value = null
  }
  // 换客户等于换了报价基准，明细行上的"上次成交"要跟着刷新
  form.items?.forEach((row) => loadLastDeal(row))
}

/** 最近成交价：优先这个客户，没有历史才退回全局最近一次（接口已兜底并回带客户名） */
async function loadLastDeal(row) {
  row._lastDeal = null
  if (!row.materialId) return
  try {
    row._lastDeal = await salesApi.lastDeal(row.materialId, form.customerId || undefined)
  } catch {
    row._lastDeal = null
  }
}

function lastDealText(row) {
  const deal = row._lastDeal
  if (!deal || deal.price == null) return ''
  const rate = Number(row._rate || 1)
  const price = (Number(deal.price) * rate).toFixed(2)
  const unit = deal.unitName ? `/${deal.unitName}` : ''
  return `${price} 元${unit} · ${deal.customerName || '-'} · ${deal.dealDate || ''}`
}

function applyLastDeal(row) {
  const deal = row._lastDeal
  if (!deal || deal.price == null) return
  row.price = Number((Number(deal.price) * Number(row._rate || 1)).toFixed(4))
}

function floorPrice(row) {
  const m = materialOf(row)
  return m && Number(m.minPrice) > 0 ? Number(m.minPrice) : 0
}

function belowFloor(row) {
  const floor = floorPrice(row)
  if (!floor) return false
  const mainPrice = Number(row.price || 0) / Number(row._rate || 1)
  return mainPrice < floor - 1e-9
}

/** 最低价是主单位口径，按副单位录入时要换算回来给人看 */
function floorInInputUnit(row) {
  const floor = floorPrice(row)
  const rate = Number(row._rate || 1)
  const m = materialOf(row)
  return `${(floor * rate).toFixed(4)} / ${m?.unitName || ''}`.trim()
}

// ---------- 多单位 ----------
function materialOf(row) {
  return materialPool.value.get(row.materialId)
}

function unitOptions(row) {
  const m = materialOf(row)
  if (!m) return []
  return m.auxUnitName ? [m.unitName, m.auxUnitName] : [m.unitName]
}

function onUnitChange(row, unit) {
  const oldRate = Number(row._rate || 1)
  const m = materialOf(row)
  const newRate = unit && m?.auxUnitName === unit ? Number(m.auxRate || 1) : 1
  if (oldRate > 0 && newRate > 0 && oldRate !== newRate) {
    row.price = Number(((Number(row.price || 0) * newRate) / oldRate).toFixed(4))
  }
  row._rate = newRate
}

function mainQtyText(row) {
  const m = materialOf(row)
  if (!m || !m.auxUnitName || row.unit !== m.auxUnitName) return ''
  return `= ${(Number(row.qty || 0) * Number(m.auxRate || 1)).toFixed(4)} ${m.unitName}`
}

function onMaterialChange(row, materialId) {
  const material = materialPool.value.get(materialId)
  if (!material) return
  row.unit = material.unitName
  row._rate = 1
  if (!row.price) {
    row.price = Number(material.salePrice || 0)
  }
  loadLastDeal(row)
}

function money(v) {
  return Number(v || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

// ---------- 明细录入：键盘流 + 字段级校验 ----------
/** 只在选了物料之后校验，避免刚新增的空行一片红 */
function qtyError(row) {
  if (!row.materialId) return ''
  const qty = Number(row.qty)
  if (!Number.isFinite(qty) || qty <= 0) return '数量需大于 0'
  return ''
}

function priceError(row) {
  if (!row.materialId) return ''
  const price = Number(row.price)
  if (!Number.isFinite(price) || price < 0) return '单价不能为负'
  return ''
}

/** 在最后一行按回车直接续一行，手不用离开键盘 */
function addRowIfLast(index) {
  if (index !== form.items.length - 1) return
  form.items.push({ materialId: null, qty: 1, price: 0, unit: '', _rate: 1 })
}

/** Ctrl+D 复制当前行到下一行（保留物料、单位、数量、单价） */
function duplicateRow(index) {
  const src = form.items[index]
  if (!src) return
  form.items.splice(index + 1, 0, { ...src })
}

async function init() {
  Object.assign(form, emptyForm())
  credit.value = null
  if (props.orderId) {
    const data = await salesApi.orderDetail(props.orderId)
    Object.assign(form, {
      id: data.order.id,
      customerId: data.order.customerId,
      warehouseId: data.order.warehouseId,
      orderDate: data.order.orderDate,
      remark: data.order.remark,
      items: data.items.map((i) => ({
        materialId: i.materialId,
        qty: Number(i.inputQty ?? i.qty),
        unit: i.inputUnit || i.unitName,
        price: Number((Number(i.price) * Number(i.inputRate ?? 1)).toFixed(4)),
        _rate: Number(i.inputRate ?? 1)
      }))
    })
    // 物料总量超过首屏上限时，旧单里的物料可能不在候选池里，按编码补回来
    await ensureMaterials(data.items)
  } else {
    form.customerId = props.customers[0]?.id || null
    form.warehouseId = props.warehouses[0]?.id || null
    form.items = [{ materialId: null, qty: 1, price: 0 }]
  }
  loadCredit()
  form.items.forEach((row) => loadLastDeal(row))
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) init()
  }
)

/** 保存前的统一校验，两个入口共用 */
function validate() {
  if (!form.customerId) {
    ElMessage.warning('请选择客户')
    return false
  }
  if (!form.items.length || form.items.some((i) => !i.materialId)) {
    ElMessage.warning('请补全明细行')
    return false
  }
  // 字段级错误已经在行下标红，这里只拦一次并说明有几处
  const badRows = form.items.filter((row) => qtyError(row) || priceError(row))
  if (badRows.length) {
    ElMessage.warning(`有 ${badRows.length} 行数量或单价不合法，已在对应字段下方标红`)
    return false
  }
  return true
}

/** 落库并返回单据 id：新建时后端返回新 id，编辑时沿用原 id */
async function persist() {
  const id = await salesApi.saveOrder({
    ...form,
    items: form.items.map(({ _rate, ...item }) => item)
  })
  return id ?? form.id
}

function close() {
  emit('update:modelValue', false)
  emit('saved')
}

async function saveDraft() {
  if (!validate()) return
  savingMode.value = 'draft'
  saving.value = true
  try {
    await persist()
    ElMessage.success('已保存草稿')
    close()
  } catch (e) {
    // 保存本身失败：停在弹窗，已填内容不动，错误提示由请求拦截器统一给出
  } finally {
    saving.value = false
    savingMode.value = ''
  }
}

async function saveAndSubmit() {
  if (!validate()) return
  savingMode.value = 'submit'
  saving.value = true
  let docId
  try {
    docId = await persist()
  } catch (e) {
    saving.value = false
    savingMode.value = ''
    return
  }
  try {
    const res = await salesApi.confirmOrder(docId, { silent: true })
    // 同采购：先说下一步，再附后端原因
    ElMessage.success(submitResultMessage(res, '已确认，可直接出库'))
    close()
  } catch (e) {
    ElMessage.warning('已保存为草稿，但提交失败：' + (e?.message || '请到列表手动提交'))
    close()
  } finally {
    saving.value = false
    savingMode.value = ''
  }
}
</script>

<style scoped>
.add-row {
  margin-top: 10px;
  width: 100%;
  border-style: dashed;
}
.total-line {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--lite-border);
  display: flex;
  align-items: baseline;
  justify-content: flex-end;
  gap: 10px;
  font-size: 14px;
}
.total-label {
  color: var(--lite-text-secondary);
}
.total-value {
  font-size: 20px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  color: var(--lite-text);
}
.items-table :deep(.el-input-number .el-input__inner) {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.items-table :deep(.col-amount .cell) {
  font-variant-numeric: tabular-nums;
  font-weight: 500;
}
.credit-line {
  margin: 0 0 16px;
  padding: 6px 10px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--lite-text-secondary);
  background: var(--lite-primary-soft);
  border-left: 3px solid var(--lite-primary);
  border-radius: var(--lite-radius-sm);
}
.credit-line.over {
  color: var(--lite-danger);
  background: var(--lite-danger-soft);
  border-left-color: var(--lite-danger);
}
.floor-warn {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.3;
  color: var(--lite-danger);
}
.last-deal {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.4;
  color: var(--lite-text-muted);
}
.floor-hint {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.3;
}
.field-error {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.3;
  color: var(--lite-danger);
}
</style>