<template>
  <div class="page" role="region" aria-label="审批中心" :aria-busy="loading ? 'true' : 'false'">
    <div class="card">
      <div class="page-toolbar approvals-toolbar">
        <ColumnSetting :prefs="activePrefs" />
        <div class="spacer"></div>
      </div>

      <el-tabs v-model="tab" @tab-change="onTabChange">
        <el-tab-pane name="pending">
          <template #label>
            <span>待我审批</span>
            <el-badge v-if="pendingCount > 0" :value="pendingCount" class="tab-badge" />
          </template>
        </el-tab-pane>
        <el-tab-pane label="我已处理" name="handled" />
        <el-tab-pane label="我发起的" name="mine" />
      </el-tabs>

      <el-table v-if="tab === 'pending'" :data="rows" v-loading="loading" stripe border>
        <el-table-column v-if="pendingPrefs.showCol('单号')" prop="bizNo" label="单号" width="170" />
        <el-table-column v-if="pendingPrefs.showCol('类型')" prop="bizTypeLabel" label="类型" width="110" />
        <el-table-column v-if="pendingPrefs.showCol('申请人')" prop="applicantName" label="申请人" width="110" />
        <el-table-column v-if="pendingPrefs.showCol('金额')" label="金额" width="120" align="right">
          <template #default="{ row }">{{ money(row.amount) }}</template>
        </el-table-column>
        <el-table-column v-if="pendingPrefs.showCol('当前节点')" prop="nodeName" label="当前节点" width="140" />
        <el-table-column v-if="pendingPrefs.showCol('提交时间')" label="提交时间" width="200">
          <template #default="{ row }">
            <span>{{ formatTime(row.createdAt) }}</span>
            <el-tooltip v-if="row.overdueHours"
              :content="`已等待 ${row.overdueHours} 小时${row.remindCount ? '，已提醒 ' + row.remindCount + ' 次' : ''}`">
              <el-tag type="danger" size="small" effect="plain" class="overdue-tag">
                超时 {{ row.overdueHours }}h
              </el-tag>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
            <el-button link type="success" @click="approve(row)">通过</el-button>
            <el-button link type="danger" @click="openReject(row)">驳回</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-table v-else-if="tab === 'handled'" :data="rows" v-loading="loading" stripe border>
        <el-table-column v-if="handledPrefs.showCol('单号')" prop="bizNo" label="单号" width="170" />
        <el-table-column v-if="handledPrefs.showCol('类型')" prop="bizTypeLabel" label="类型" width="110" />
        <el-table-column v-if="handledPrefs.showCol('申请人')" prop="applicantName" label="申请人" width="110" />
        <el-table-column v-if="handledPrefs.showCol('处理节点')" prop="nodeName" label="处理节点" width="140" />
        <el-table-column v-if="handledPrefs.showCol('结果')" label="结果" width="110">
          <template #default="{ row }">
            <el-tag :type="row.status === 'APPROVED' ? 'success' : row.status === 'REJECTED' ? 'danger' : 'info'" size="small">
              {{ taskStatusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="handledPrefs.showCol('意见')" prop="comment" label="意见" min-width="180" show-overflow-tooltip />
        <el-table-column v-if="handledPrefs.showCol('处理时间')" prop="handledAt" label="处理时间" width="170" />
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-table v-else :data="mineRows" v-loading="loading" stripe border>
        <el-table-column v-if="minePrefs.showCol('单号')" prop="bizNo" label="单号" width="170" />
        <el-table-column v-if="minePrefs.showCol('流程')" prop="defName" label="流程" width="150" />
        <el-table-column v-if="minePrefs.showCol('摘要')" prop="title" label="摘要" min-width="180" show-overflow-tooltip />
        <el-table-column v-if="minePrefs.showCol('金额')" label="金额" width="120" align="right">
          <template #default="{ row }">{{ money(row.amount) }}</template>
        </el-table-column>
        <el-table-column v-if="minePrefs.showCol('状态')" label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="instanceType(row.status)" size="small">{{ instanceStatusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="minePrefs.showCol('当前节点')" prop="currentNodeName" label="当前节点" width="140" />
        <el-table-column v-if="minePrefs.showCol('提交时间')" prop="createdAt" label="提交时间" width="170">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="150" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">流转详情</el-button>
            <el-popconfirm v-if="row.status === 'RUNNING'" title="撤回后单据回到草稿，确认撤回？"
              @confirm="withdraw(row)">
              <template #reference><el-button link type="danger">撤回</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination class="pager" layout="total, sizes, prev, pager, next" :total="total"
        :current-page="query.page" :page-size="query.size" :page-sizes="[20, 50, 100]"
        @size-change="(s) => { query.size = s; query.page = 1; load() }"
        @current-change="(p) => { query.page = p; load() }" />
    </div>

    <!-- 流转详情：节点路径 + 每个节点的操作人与意见 -->
    <el-drawer v-model="drawer" title="审批流转详情" size="520px">
      <div v-loading="detailLoading">
        <template v-if="detail">
          <el-descriptions :column="2" border size="small">
            <el-descriptions-item label="单号">{{ detail.instance.bizNo }}</el-descriptions-item>
            <el-descriptions-item label="流程">{{ detail.instance.defName }}</el-descriptions-item>
            <el-descriptions-item label="摘要" :span="2">{{ detail.instance.title }}</el-descriptions-item>
            <el-descriptions-item label="金额">{{ money(detail.instance.amount) }}</el-descriptions-item>
            <el-descriptions-item label="状态">
              <el-tag :type="instanceType(detail.instance.status)" size="small">
                {{ instanceStatusText(detail.instance.status) }}
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="申请人">{{ detail.instance.applicantName }}</el-descriptions-item>
            <el-descriptions-item label="提交时间">{{ formatTime(detail.instance.createdAt) }}</el-descriptions-item>
          </el-descriptions>

          <div v-if="bizTarget" class="drawer-actions">
            <el-button link type="primary" @click="openBiz">
              <el-icon><Document /></el-icon>查看{{ detail.instance.bizTypeLabel || '单据' }}明细
            </el-button>
            <span class="muted">审批前建议先核对单据明细</span>
          </div>

          <el-timeline class="timeline">
            <el-timeline-item v-for="item in timeline" :key="item.key" :type="item.type" :timestamp="item.time">
              <div class="tl-title">{{ item.title }}</div>
              <div v-for="(line, idx) in item.lines" :key="idx" class="tl-line">{{ line }}</div>
            </el-timeline-item>
          </el-timeline>
        </template>
        <el-empty v-else description="没有审批记录" />
      </div>
    </el-drawer>

    <el-dialog v-model="rejectVisible" title="驳回" width="460px">
      <el-form label-width="90px">
        <el-form-item label="驳回方式">
          <el-radio-group v-model="rejectForm.mode">
            <el-radio value="PREV">退回上一节点重审</el-radio>
            <el-radio value="INITIATOR">打回整单给发起人</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="驳回原因">
          <el-input v-model="rejectForm.comment" type="textarea" :rows="3" placeholder="写清原因，申请人据此修改" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rejectVisible = false">取消</el-button>
        <el-button type="danger" :loading="acting" @click="confirmReject">确认驳回</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import { workflowApi } from '../../api'
import { useUserStore } from '../../stores/user'
import { formatTime } from '../../utils/format'
import ColumnSetting from '../../components/ColumnSetting.vue'
import { useColumnPrefs } from '../../composables/useColumnPrefs'

const router = useRouter()
const userStore = useUserStore()

/** 审批中心只认业务类型，具体落在哪个列表页由这里映射；没配的就不给跳 */
const BIZ_ROUTES = {
  PUR_ORDER: { path: '/pur/orders', perm: 'menu:purchase' },
  SAL_ORDER: { path: '/sal/orders', perm: 'menu:sales' }
}

const tab = ref('pending')
const rows = ref([])
const mineRows = ref([])
const total = ref(0)
const loading = ref(false)
const acting = ref(false)
const pendingCount = ref(0)
const query = reactive({ page: 1, size: 20 })

/* 三个页签列不同，各存一套；工具栏那块跟着当前页签走 */
const pendingPrefs = useColumnPrefs('wf-approvals-pending', ['单号', '类型', '申请人', '金额', '当前节点', '提交时间'])
const handledPrefs = useColumnPrefs('wf-approvals-handled', ['单号', '类型', '申请人', '处理节点', '结果', '意见', '处理时间'])
const minePrefs = useColumnPrefs('wf-approvals-mine', ['单号', '流程', '摘要', '金额', '状态', '当前节点', '提交时间'])
const activePrefs = computed(() => (tab.value === 'handled' ? handledPrefs : tab.value === 'mine' ? minePrefs : pendingPrefs))

const drawer = ref(false)
const detail = ref(null)
const detailLoading = ref(false)

const rejectVisible = ref(false)
const rejectForm = reactive({ id: null, comment: '', mode: 'PREV' })

function money(v) {
  if (v === null || v === undefined) return '-'
  return Number(v).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

function taskStatusText(s) {
  return { PENDING: '待处理', APPROVED: '已通过', REJECTED: '已驳回', CANCELLED: '已失效' }[s] || s
}

function instanceStatusText(s) {
  return { RUNNING: '审批中', APPROVED: '已通过', REJECTED: '已驳回', WITHDRAWN: '已撤回' }[s] || s
}

function instanceType(s) {
  return { RUNNING: 'warning', APPROVED: 'success', REJECTED: 'danger', WITHDRAWN: 'info' }[s] || ''
}

async function load() {
  loading.value = true
  try {
    if (tab.value === 'mine') {
      const data = await workflowApi.instances({ ...query })
      mineRows.value = data.records
      total.value = data.total
    } else {
      const data = tab.value === 'handled'
        ? await workflowApi.handled({ ...query })
        : await workflowApi.pending({ ...query })
      rows.value = data.records
      total.value = data.total
    }
  } finally {
    loading.value = false
  }
  refreshCount()
}

async function refreshCount() {
  try {
    pendingCount.value = await workflowApi.pendingCount()
  } catch (e) {
    pendingCount.value = 0
  }
}

function onTabChange() {
  query.page = 1
  load()
}

/** 当前详情能不能跳到单据：类型有映射 + 有对应菜单权限，两个条件都满足才给入口 */
const bizTarget = computed(() => {
  const inst = detail.value?.instance
  if (!inst) return null
  const cfg = BIZ_ROUTES[inst.bizType]
  if (!cfg || !userStore.can(cfg.perm)) return null
  return cfg
})

function openBiz() {
  const inst = detail.value?.instance
  if (!inst || !bizTarget.value) return
  // 带上 id，采购/销售订单页会据此直接打开明细，省掉再搜一遍单号
  drawer.value = false
  router.push({ path: bizTarget.value.path, query: { id: inst.bizId } })
}

async function openDetail(row) {
  drawer.value = true
  detailLoading.value = true
  detail.value = null
  try {
    detail.value = await workflowApi.instanceDetail(row.instanceId || row.id)
  } finally {
    detailLoading.value = false
  }
}

/** 时间轴：提交节点 + 流程里配置的每个节点，未走到的节点也显示，方便发起人看"还差谁" */
const timeline = computed(() => {
  const d = detail.value
  if (!d) return []
  const items = [{
    key: 'submit',
    title: `发起申请 · ${d.instance.applicantName || ''}`,
    time: d.instance.createdAt,
    type: 'primary',
    lines: [`${d.instance.title || ''}`]
  }]
  const bySeq = {}
  for (const t of d.tasks || []) {
    bySeq[t.seqNo] = bySeq[t.seqNo] || []
    bySeq[t.seqNo].push(t)
  }
  for (const n of d.nodes || []) {
    const list = bySeq[n.seqNo] || []
    const pending = list.filter(t => t.status === 'PENDING')
    // 退回上一节点后重审时，同一节点会同时存在"旧的驳回"和"新的通过"记录。
    // 只看"有没有驳回"会把已走完的节点显示成驳回，所以按最后处理的一条判定。
    const handled = list.filter(t => t.handledAt)
      .sort((a, b) => (a.handledAt < b.handledAt ? -1 : a.handledAt > b.handledAt ? 1 : 0))
    const last = handled[handled.length - 1]
    let status = '未开始'
    let type = 'info'
    if (pending.length) {
      status = '审批中'
      type = 'warning'
    } else if (last && last.status === 'REJECTED') {
      status = last.rejectMode === 'PREV' ? '已退回上一节点' : '已驳回'
      type = 'danger'
    } else if (last && last.status === 'SKIPPED' && handled.every(t => t.status === 'SKIPPED')) {
      status = '无人可批已跳过'
      type = 'info'
    } else if (list.length) {
      status = '已通过'
      type = 'success'
    }
    const lines = []
    // 「部门经理审批」这类节点名只说明规则，不代表实际批的人：
    // 负责人自己提单时由上级代批，所以把解析规则与真实处理人都摊开写
    if (n.operatorType === 'DEPT_MANAGER' && n.operatorLabel) {
      lines.push(`规则：${n.operatorLabel}`)
    }
    lines.push(...list.map(t => {
      const who = t.handledByName || t.assigneeName || ''
      if (t.status === 'PENDING') return `${who}：待处理`
      if (t.status === 'CANCELLED') return `${who}：已失效`
      if (t.status === 'SKIPPED') return `${who} 自动跳过${t.comment ? '：' + t.comment : ''}`
      const verb = t.status === 'APPROVED' ? '通过' : '驳回'
      return `实际处理人：${who} ${verb}${t.handledAt ? ' · ' + t.handledAt : ''}${t.comment ? '：' + t.comment : ''}`
    }))
    items.push({
      key: n.seqNo,
      title: `${n.name} · ${status}`,
      time: last?.handledAt,
      type,
      lines: lines.length ? lines : ['等待流转至此节点']
    })
  }
  return items
})

async function approve(row) {
  let comment = ''
  try {
    const res = await ElMessageBox.prompt('审批意见（可留空）', '通过', {
      confirmButtonText: '确认通过',
      cancelButtonText: '取消',
      inputType: 'textarea'
    })
    comment = res.value || ''
  } catch (e) {
    return
  }
  acting.value = true
  try {
    await workflowApi.approve(row.id, comment)
    ElMessage.success('已通过')
    // 先本地减一让红点立刻跟着变，再向后端对一次真实条数
    pendingCount.value = Math.max(0, pendingCount.value - 1)
    await load()
    await refreshCount()
  } finally {
    acting.value = false
  }
}

function openReject(row) {
  rejectForm.id = row.id
  rejectForm.comment = ''
  rejectForm.mode = 'PREV'
  rejectVisible.value = true
}

async function confirmReject() {
  if (!rejectForm.comment.trim()) {
    ElMessage.warning('请填写驳回原因')
    return
  }
  acting.value = true
  try {
    await workflowApi.reject(rejectForm.id, rejectForm.comment, rejectForm.mode)
    ElMessage.success(rejectForm.mode === 'PREV' ? '已退回上一节点' : '已打回给发起人')
    rejectVisible.value = false
    pendingCount.value = Math.max(0, pendingCount.value - 1)
    await load()
    await refreshCount()
  } finally {
    acting.value = false
  }
}

async function withdraw(row) {
  await workflowApi.withdraw(row.id)
  ElMessage.success('已撤回，单据回到草稿')
  load()
}

onMounted(load)
</script>

<style scoped>
.tab-badge {
  margin-left: 6px;
}

.pager {
  margin-top: 12px;
  justify-content: flex-end;
}

.timeline {
  margin-top: 20px;
  padding-left: 4px;
}

.overdue-tag {
  margin-left: 6px;
}

.drawer-actions {
  margin-top: 14px;
  display: flex;
  align-items: center;
  gap: 10px;
}

.drawer-actions .muted {
  color: #909399;
  font-size: 12px;
}

.tl-title {
  font-weight: 600;
  font-size: 13px;
}

.tl-line {
  color: #5b6474;
  font-size: 12px;
  margin-top: 4px;
  line-height: 1.7;
}
</style>
