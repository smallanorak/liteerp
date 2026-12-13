<template>
  <el-dialog
    :model-value="modelValue"
    title="采购入库"
    width="760px"
    @update:model-value="(v) => emit('update:modelValue', v)"
  >
    <div class="muted" style="margin-bottom: 10px">
      订单 {{ order?.order?.docNo }} · 供应商 {{ order?.order?.supplierName }}
    </div>
    <el-form label-width="90px">
      <el-form-item label="入库仓库">
        <el-select v-model="form.warehouseId" style="width: 260px">
          <el-option v-for="w in warehouses" :key="w.id" :label="w.name" :value="w.id" />
        </el-select>
      </el-form-item>
    </el-form>
    <el-table :data="form.items" border size="small">
      <el-table-column prop="materialName" label="物料" min-width="180" />
      <el-table-column prop="unitName" label="单位" width="70" />
      <el-table-column label="订购数量" width="110" align="right">
        <template #default="{ row }">{{ row.orderQty }}</template>
      </el-table-column>
      <el-table-column label="已入库" width="100" align="right">
        <template #default="{ row }">{{ row.receivedQty }}</template>
      </el-table-column>
      <el-table-column label="本次入库" width="140">
        <template #default="{ row }">
          <el-input-number v-model="row.qty" :min="0.001" :precision="3" :controls="false" style="width: 100%" />
        </template>
      </el-table-column>
      <el-table-column label="批次号" width="170">
        <template #default="{ row }">
          <el-input v-model="row.batchNo" size="small" :placeholder="row.batchManaged ? '该物料必填' : '可选'" />
        </template>
      </el-table-column>
    </el-table>
    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">确认入库</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { purchaseApi } from '../../../api'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  /** 订单详情：{ order, items } */
  order: { type: Object, default: null },
  warehouses: { type: Array, default: () => [] },
  materials: { type: Array, default: () => [] }
})
const emit = defineEmits(['update:modelValue', 'received'])

const saving = ref(false)
const form = reactive({ warehouseId: null, items: [] })

watch(
  () => props.modelValue,
  (open) => {
    if (!open || !props.order) return
    const data = props.order
    form.warehouseId = data.order.warehouseId || props.warehouses[0]?.id
    form.items = data.items.map((i) => {
      const remain = Number(i.qty) - Number(i.receivedQty || 0)
      return {
        orderItemId: i.id,
        materialId: i.materialId,
        materialName: i.materialName,
        unitName: i.unitName,
        orderQty: Number(i.qty),
        receivedQty: Number(i.receivedQty || 0),
        qty: remain > 0 ? remain : 0,
        price: Number(i.price),
        batchNo: '',
        // 后端会拦，前端先标出来免得填完才发现白填一遍
        batchManaged: props.materials.find((m) => m.id === i.materialId)?.batchManaged === 1
      }
    })
  }
)

async function submit() {
  const items = form.items.filter((i) => i.qty > 0)
  if (!items.length) return ElMessage.warning('请填写入库数量')
  if (!form.warehouseId) return ElMessage.warning('请选择入库仓库')
  const missingBatch = items.find((i) => i.batchManaged && !String(i.batchNo || '').trim())
  if (missingBatch) return ElMessage.warning(`${missingBatch.materialName} 启用了批次管理，请填写批次号`)
  saving.value = true
  try {
    const receiptId = await purchaseApi.saveReceipt({
      orderId: props.order.order.id,
      warehouseId: form.warehouseId,
      items: items.map((i) => ({
        orderItemId: i.orderItemId,
        materialId: i.materialId,
        qty: i.qty,
        price: i.price,
        batchNo: String(i.batchNo || '').trim() || null
      }))
    })
    await purchaseApi.confirmReceipt(receiptId)
    ElMessage.success('入库成功，库存与应付已同步')
    emit('update:modelValue', false)
    emit('received')
  } finally {
    saving.value = false
  }
}
</script>