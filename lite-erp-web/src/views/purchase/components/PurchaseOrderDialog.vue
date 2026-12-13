<template>
  <el-dialog
    :model-value="modelValue"
    :title="form.id ? '编辑采购订单' : '新建采购订单'"
    width="min(1040px, 92vw)"
    top="5vh"
    class="order-dialog"
    @update:model-value="(v) => emit('update:modelValue', v)"
  >
    <el-form :model="form" label-width="90px">
      <el-row :gutter="16">
        <el-col :span="8">
          <el-form-item label="供应商" required>
            <el-select v-model="form.supplierId" filterable style="width: 100%">
              <el-option v-for="s in suppliers" :key="s.id" :label="s.name" :value="s.id" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="8">
          <el-form-item label="收货仓库">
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
      <el-form-item label="备注">
        <el-input v-model="form.remark" />
      </el-form-item>

      <el-table :data="form.items" border size="small" max-height="380" class="items-table">
        <el-table-column label="物料" min-width="240">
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
        <el-table-column label="单价" width="124">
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
      <el-button class="add-row" @click="addItem">+ 添加明细行</el-button>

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
import { purchaseApi } from '../../../api'
import { submitResultMessage } from '../../../utils/submitResult'
import { useMaterialPool } from '../../../composables/useMaterialPool'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  /** 传 id 为编辑，不传为新建 */
  orderId: { type: [String, Number], default: null },
  suppliers: { type: Array, default: () => [] },
  warehouses: { type: Array, default: () => [] },
  materials: { type: Array, default: () => [] }
})
const emit = defineEmits(['update:modelValue', 'saved'])

// 物料候选：首屏 200 条 + 关键字远程补齐
const { pool: materialPool, options: materialOptions, search: searchMaterials, ensure: ensureMaterials } =
  useMaterialPool(computed(() => props.materials))

const saving = ref(false)
const savingMode = ref('')
const form = reactive({ id: null, supplierId: null, warehouseId: null, orderDate: '', remark: '', items: [] })

const formTotal = computed(() =>
  form.items.reduce((sum, item) => sum + Number(item.qty || 0) * Number(item.price || 0), 0)
)

function money(value) {
  return Number(value || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

// ---------- 多单位 ----------
function materialOf(row) {
  return materialPool.value.get(row.materialId)
}

/** 该行可选的录入单位：物料配了副单位才出现第二项 */
function unitOptions(row) {
  const m = materialOf(row)
  if (!m) return []
  return m.auxUnitName ? [m.unitName, m.auxUnitName] : [m.unitName]
}

/** 切单位时把单价按比例换过去，避免"2 吨 × 3000 元/公斤"这种手滑 */
function onUnitChange(row, unit) {
  const oldRate = Number(row._rate || 1)
  const m = materialOf(row)
  const newRate = unit && m?.auxUnitName === unit ? Number(m.auxRate || 1) : 1
  if (oldRate > 0 && newRate > 0 && oldRate !== newRate) {
    row.price = Number(((Number(row.price || 0) * newRate) / oldRate).toFixed(4))
  }
  row._rate = newRate
}

/** 副单位录入时提示折合主单位数量，落库口径是主单位 */
function mainQtyText(row) {
  const m = materialOf(row)
  if (!m || !m.auxUnitName || row.unit !== m.auxUnitName) return ''
  return `= ${(Number(row.qty || 0) * Number(m.auxRate || 1)).toFixed(4)} ${m.unitName}`
}

function addItem() {
  form.items.push({ materialId: null, qty: 1, price: 0, unit: '', _rate: 1 })
}

// ---------- 明细录入：键盘流 + 字段级校验 ----------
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

function addRowIfLast(index) {
  if (index !== form.items.length - 1) return
  addItem()
}

function duplicateRow(index) {
  const src = form.items[index]
  if (!src) return
  form.items.splice(index + 1, 0, { ...src })
}

function onMaterialChange(row, materialId) {
  const material = materialPool.value.get(materialId)
  if (!material) return
  row.unit = material.unitName
  row._rate = 1
  if (!row.price) {
    row.price = Number(material.purchasePrice || 0)
  }
}

async function init() {
  Object.assign(form, { id: null, supplierId: null, warehouseId: null, orderDate: '', remark: '', items: [] })
  if (props.orderId) {
    const data = await purchaseApi.orderDetail(props.orderId)
    Object.assign(form, {
      id: data.order.id,
      supplierId: data.order.supplierId,
      warehouseId: data.order.warehouseId,
      orderDate: data.order.orderDate,
      remark: data.order.remark,
      items: data.items.map((i) => ({
        materialId: i.materialId,
        qty: Number(i.inputQty ?? i.qty),
        unit: i.inputUnit || i.unitName,
        // 主单位单价 × 换算率 = 用户当初填的副单位单价
        price: Number((Number(i.price) * Number(i.inputRate ?? 1)).toFixed(4)),
        _rate: Number(i.inputRate ?? 1)
      }))
    })
    // 旧单里的物料可能不在首屏 200 条内，按编码补回候选池
    await ensureMaterials(data.items)
  } else {
    form.supplierId = props.suppliers[0]?.id || null
    form.warehouseId = props.warehouses[0]?.id || null
    form.orderDate = new Date().toISOString().slice(0, 10)
    form.items = [{ materialId: null, qty: 1, price: 0 }]
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) init()
  }
)

/** 保存前的统一校验，两个入口共用 */
function validate() {
  if (!form.supplierId) {
    ElMessage.warning('请选择供应商')
    return false
  }
  if (!form.items.length || form.items.some((i) => !i.materialId)) {
    ElMessage.warning('请补全明细行')
    return false
  }
  const badRows = form.items.filter((row) => qtyError(row) || priceError(row))
  if (badRows.length) {
    ElMessage.warning(`有 ${badRows.length} 行数量或单价不合法，已在对应字段下方标红`)
    return false
  }
  return true
}

/** 落库并返回单据 id：新建时后端返回新 id，编辑时沿用原 id */
async function persist() {
  const id = await purchaseApi.saveOrder({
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
    // 没落库，什么都不用补偿
    saving.value = false
    savingMode.value = ''
    return
  }
  try {
    // silent：失败信息由这里统一成一句人话，避免再叠一条红色全局提示
    const res = await purchaseApi.confirmOrder(docId, { silent: true })
    // 主文案固定说"现在能干什么"，后端给的原因跟在后面，
    // 反过来会让提示变成一句解释，用户反而看不出下一步
    ElMessage.success(submitResultMessage(res, '已确认，可直接入库'))
    close()
  } catch (e) {
    // 单据已经存成草稿，必须让用户知道"东西还在"，别以为白填了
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
.field-error {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.3;
  color: var(--lite-danger);
}

/* 明细区：数字右对齐 + 等宽，长表单在弹窗内滚动 */
.items-table :deep(.el-input-number .el-input__inner) {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.items-table :deep(.col-amount .cell) {
  font-variant-numeric: tabular-nums;
  font-weight: 500;
}
</style>