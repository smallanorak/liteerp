<template>
  <div class="page">
    <div class="page-toolbar">
      <span class="muted">一个业务类型一条流程；停用后该业务的单据直接确认，不走审批。</span>
      <div class="spacer"></div>
      <el-button type="primary" @click="openEditor()">
        <el-icon><Plus /></el-icon>新增流程
      </el-button>
    </div>

    <div class="card">
      <el-table :data="rows" v-loading="loading" border>
        <el-table-column type="expand">
          <template #default="{ row }">
            <div class="node-preview">
              <div v-for="n in row.nodes" :key="n.id || n.seqNo" class="node-chip">
                <span class="chip-seq">{{ n.seqNo }}</span>
                <span class="chip-name">{{ n.name }}</span>
                <span class="chip-op">{{ operatorText(n) }}</span>
                <el-tag size="small" :type="n.approveMode === 'ALL' ? 'warning' : 'info'">
                  {{ n.approveMode === 'ALL' ? '会签' : '或签' }}
                </el-tag>
              </div>
              <span v-if="!row.nodes?.length" class="muted">未配置节点</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="code" label="编码" width="140" />
        <el-table-column prop="name" label="流程名称" width="180" />
        <el-table-column prop="bizTypeLabel" label="业务类型" width="130" />
        <el-table-column label="触发金额" width="120" align="right">
          <template #default="{ row }">{{ Number(row.minAmount) > 0 ? '≥ ' + row.minAmount : '全部单据' }}</template>
        </el-table-column>
        <el-table-column label="审批链" min-width="240">
          <template #default="{ row }">
            <span class="chain">{{ row.nodes?.map(n => n.name).join(' → ') || '未配置' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="启用" width="90" align="center">
          <template #default="{ row }">
            <el-switch :model-value="row.enabled === 1" @change="(v) => toggle(row, v)" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEditor(row)">编辑</el-button>
            <el-popconfirm title="删除后不可恢复，确认删除该流程？" @confirm="remove(row)">
              <template #reference><el-button link type="danger">删除</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="visible" :title="form.id ? '编辑流程' : '新增流程'" width="820px" top="5vh"
      class="def-dialog">
      <div class="dialog-scroll">
      <el-form :model="form" label-width="90px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="流程编码" required>
              <el-input v-model="form.code" placeholder="如 WF-PUR-ORDER" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="流程名称" required>
              <el-input v-model="form.name" placeholder="如 采购订单审批" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="业务类型" required>
              <el-select v-model="form.bizType" style="width: 100%" :disabled="!!form.id">
                <el-option v-for="t in bizTypes" :key="t.code" :label="t.label" :value="t.code" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="触发金额">
              <el-input-number v-model="form.minAmount" :min="0" :step="1000" :precision="2"
                style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="启用">
              <el-switch v-model="form.enabled" :active-value="1" :inactive-value="0" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="备注">
              <el-input v-model="form.remark" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>

      <el-divider content-position="left">审批节点（按顺序执行）</el-divider>

      <div v-for="(node, idx) in form.nodes" :key="idx" class="node-editor">
        <div class="node-head">
          <span class="node-seq">第 {{ idx + 1 }} 步</span>
          <div class="spacer"></div>
          <el-button link :disabled="idx === 0" @click="move(idx, -1)">上移</el-button>
          <el-button link :disabled="idx === form.nodes.length - 1" @click="move(idx, 1)">下移</el-button>
          <el-button link type="danger" :disabled="form.nodes.length === 1" @click="form.nodes.splice(idx, 1)">删除</el-button>
        </div>
        <el-row :gutter="10">
          <el-col :span="7">
            <el-form-item label="节点名称" label-width="74px">
              <el-input v-model="node.name" placeholder="如 部门主管审批" />
            </el-form-item>
          </el-col>
          <el-col :span="7">
            <el-form-item label="操作人" label-width="64px">
              <el-select v-model="node.operatorType" style="width: 100%" @change="() => onTypeChange(node)">
                <el-option label="部门主管" value="DEPT_MANAGER" />
                <el-option label="指定角色" value="ROLE" />
                <el-option label="指定人员" value="USER" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="6">
            <el-form-item label="方式" label-width="52px">
              <el-select v-model="node.approveMode" style="width: 100%">
                <el-option label="或签（任一人）" value="ANY" />
                <el-option label="会签（全员）" value="ALL" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>

        <div v-if="node.operatorType === 'DEPT_MANAGER'" class="hint">
          取申请人所在部门的负责人；申请人本人就是负责人时，自动上探到上级部门负责人。
        </div>

        <el-row v-else :gutter="10">
          <el-col :span="10">
            <el-form-item label="角色筛选" label-width="74px">
              <el-select v-model="node.roleFilter" clearable placeholder="不限" style="width: 100%"
                @change="(v) => loadCandidates(node, v)">
                <el-option v-for="r in roles" :key="r.code" :label="r.name" :value="r.code" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="14">
            <el-form-item :label="node.operatorType === 'ROLE' ? '角色' : '人员'" label-width="52px"
              :required="node.operatorType === 'ROLE'">
              <el-select v-if="node.operatorType === 'ROLE'" v-model="node.operatorValue" style="width: 100%">
                <el-option v-for="r in roles" :key="r.code" :label="r.name" :value="r.code" />
              </el-select>
              <el-select v-else v-model="node.operatorValue" filterable clearable style="width: 100%"
                placeholder="选择审批人">
                <el-option v-for="u in node.candidates" :key="u.id" :label="`${u.realName}（${u.username}）`"
                  :value="String(u.id)" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
      </div>

      <el-button plain style="width: 100%" @click="addNode">+ 添加节点</el-button>
      </div>

      <template #footer>
        <el-button @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { workflowApi, orgApi } from '../../api'

const rows = ref([])
const roles = ref([])
const bizTypes = ref([])
const allUsers = ref([])
const loading = ref(false)
const saving = ref(false)
const visible = ref(false)

const form = reactive({ id: null, code: '', name: '', bizType: '', minAmount: 0, enabled: 1, remark: '', nodes: [] })

function operatorText(n) {
  if (n.operatorType === 'DEPT_MANAGER') return n.operatorLabel || '部门主管'
  return n.operatorLabel || n.operatorValue
}

async function load() {
  loading.value = true
  try {
    rows.value = await workflowApi.definitions()
  } finally {
    loading.value = false
  }
}

function blankNode() {
  return {
    name: '部门主管审批',
    operatorType: 'DEPT_MANAGER',
    operatorValue: null,
    roleFilter: '',
    approveMode: 'ANY',
    candidates: allUsers.value
  }
}

async function openEditor(row) {
  // 业务类型下拉按"当前还没被占用的"拉取：编辑时把自己那条排除，
  // 直接给全部枚举会让用户选到已被占用的类型，保存时才报错
  bizTypes.value = (await workflowApi.bizTypes(row?.id)) || []
  if (!row && !bizTypes.value.length) {
    ElMessage.warning('所有业务类型都已配置流程，不能新增')
    return
  }
  Object.assign(form, row
    ? {
        id: row.id, code: row.code, name: row.name, bizType: row.bizType,
        minAmount: Number(row.minAmount || 0), enabled: row.enabled, remark: row.remark || '',
        nodes: (row.nodes || []).map(n => ({
          name: n.name,
          operatorType: n.operatorType,
          operatorValue: n.operatorValue ? String(n.operatorValue) : null,
          roleFilter: n.operatorType === 'ROLE' ? n.operatorValue : (n.operatorType === 'USER' ? '' : ''),
          approveMode: n.approveMode || 'ANY',
          operatorLabel: n.operatorLabel,
          candidates: allUsers.value
        }))
      }
    : {
        id: null, code: '', name: '', bizType: bizTypes.value[0]?.code || '',
        minAmount: 0, enabled: 1, remark: '', nodes: [blankNode()]
      })
  visible.value = true
}

function addNode() {
  form.nodes.push(blankNode())
}

function move(idx, delta) {
  const target = idx + delta
  const list = form.nodes
  ;[list[idx], list[target]] = [list[target], list[idx]]
}

function onTypeChange(node) {
  node.operatorValue = null
  node.roleFilter = ''
  node.candidates = allUsers.value
}

async function loadCandidates(node, roleCode) {
  node.operatorValue = null
  node.candidates = roleCode
    ? await orgApi.userOptions({ roleCode })
    : allUsers.value
}

async function save() {
  if (!form.code.trim() || !form.name.trim() || !form.bizType) {
    ElMessage.warning('编码、名称、业务类型必填')
    return
  }
  for (const [i, n] of form.nodes.entries()) {
    if (!n.name?.trim()) {
      ElMessage.warning(`第 ${i + 1} 步缺少节点名称`)
      return
    }
    if (n.operatorType !== 'DEPT_MANAGER' && !n.operatorValue) {
      ElMessage.warning(`第 ${i + 1} 步未指定${n.operatorType === 'ROLE' ? '角色' : '人员'}`)
      return
    }
  }
  saving.value = true
  try {
    await workflowApi.saveDefinition({
      id: form.id,
      code: form.code,
      name: form.name,
      bizType: form.bizType,
      minAmount: form.minAmount,
      enabled: form.enabled,
      remark: form.remark,
      nodes: form.nodes.map((n, i) => ({
        seqNo: i + 1,
        name: n.name,
        operatorType: n.operatorType,
        operatorValue: n.operatorType === 'DEPT_MANAGER' ? null : String(n.operatorValue),
        approveMode: n.approveMode
      }))
    })
    ElMessage.success('已保存')
    visible.value = false
    load()
  } finally {
    saving.value = false
  }
}

async function toggle(row, enabled) {
  await workflowApi.toggleDefinition(row.id, enabled ? 1 : 0)
  ElMessage.success(enabled ? '已启用' : '已停用')
  load()
}

async function remove(row) {
  await workflowApi.removeDefinition(row.id)
  ElMessage.success('已删除')
  load()
}

onMounted(async () => {
  const [r, t, u] = await Promise.all([orgApi.roleOptions(), workflowApi.bizTypes(), orgApi.userOptions({})])
  roles.value = r || []
  bizTypes.value = t || []
  allUsers.value = u || []
  load()
})
</script>

<style scoped>
.node-preview {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 4px 12px;
}

.node-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  background: #f5f7fa;
  border: 1px solid #e6e9ef;
  border-radius: 14px;
  padding: 4px 12px;
}

.chip-seq {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #3b82f6;
  color: #fff;
  font-size: 11px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.chip-name {
  font-size: 13px;
  font-weight: 600;
}

.chip-op {
  font-size: 12px;
  color: var(--lite-text-muted);
}

.chain {
  font-size: 13px;
  color: #374151;
}

.node-editor {
  border: 1px solid #e9edf3;
  border-radius: 6px;
  padding: 10px 12px 0;
  margin-bottom: 10px;
}

.node-head {
  display: flex;
  align-items: center;
  margin-bottom: 8px;
}

.spacer {
  flex: 1;
}

.dialog-scroll {
  max-height: 64vh;
  overflow-y: auto;
  overflow-x: hidden;
  padding-right: 4px;
}

.node-head :deep(.el-button) {
  margin-left: 4px;
}

.node-seq {
  font-weight: 600;
  font-size: 13px;
}

.hint {
  font-size: 12px;
  color: #8a94a6;
  padding: 0 0 10px 74px;
}
</style>