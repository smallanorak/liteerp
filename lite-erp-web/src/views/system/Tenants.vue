<template>
  <div class="page">
    <div class="page-toolbar">
      <el-input v-model="query.keyword" placeholder="编码 / 名称 / 联系人" clearable style="width: 240px"
        @keyup.enter="reload" @clear="reload" />
      <el-button @click="reload">查询</el-button>
      <div class="spacer"></div>
      <el-button type="primary" :disabled="!can('sys:tenant')" @click="openCreate">开通租户</el-button>
    </div>

    <div class="card">
      <el-table :data="rows" v-loading="loading" stripe border>
        <el-table-column prop="code" label="租户编码" width="140" />
        <el-table-column prop="name" label="名称" min-width="180" />
        <el-table-column prop="plan" label="套餐" width="110" />
        <el-table-column prop="contactName" label="联系人" width="120" />
        <el-table-column prop="contactPhone" label="电话" width="140" />
        <el-table-column prop="expireAt" label="到期时间" width="170" />
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'">
              {{ row.status === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.status === 1" link type="warning" @click="toggle(row, 0)">停用</el-button>
            <el-button v-else link type="success" @click="toggle(row, 1)">启用</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination class="pager" layout="total, sizes, prev, pager, next" :total="total"
        :current-page="query.page" :page-size="query.size" :page-sizes="[20, 50, 100]"
        @size-change="(s) => { query.size = s; query.page = 1; load() }"
        @current-change="(p) => { query.page = p; load() }" />
    </div>

    <el-dialog v-model="formVisible" title="开通租户" width="600px" :close-on-click-modal="false">
      <el-alert type="info" :closable="false" show-icon style="margin-bottom: 14px"
        title="开通时会自动创建 5 个内置角色、默认授权和该租户的管理员账号，登录即可用" />
      <el-form label-width="100px">
        <el-form-item label="租户编码" required>
          <el-input v-model="form.code" placeholder="小写字母/数字/下划线，如 acme" />
        </el-form-item>
        <el-form-item label="租户名称" required>
          <el-input v-model="form.name" placeholder="如 青岛某某贸易有限公司" />
        </el-form-item>
        <el-form-item label="套餐">
          <el-select v-model="form.plan" style="width: 180px">
            <el-option label="FREE" value="FREE" />
            <el-option label="STANDARD" value="STANDARD" />
            <el-option label="ENTERPRISE" value="ENTERPRISE" />
          </el-select>
        </el-form-item>
        <el-form-item label="联系人">
          <el-input v-model="form.contactName" />
        </el-form-item>
        <el-form-item label="联系电话">
          <el-input v-model="form.contactPhone" />
        </el-form-item>
        <el-form-item label="管理员账号">
          <el-input v-model="form.adminUsername" placeholder="默认 admin" />
        </el-form-item>
        <el-form-item label="初始密码">
          <el-input v-model="form.adminPassword" type="password" show-password
            placeholder="默认 admin123，首次登录后请修改" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">开通</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { tenantApi } from '../../api'
import { useUserStore } from '../../stores/user'

const userStore = useUserStore()
const can = (code) => userStore.can(code)

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ page: 1, size: 20, keyword: '' })
const formVisible = ref(false)
const saving = ref(false)
const form = reactive({
  code: '', name: '', plan: 'STANDARD', contactName: '', contactPhone: '',
  adminUsername: 'admin', adminPassword: ''
})

async function load() {
  loading.value = true
  try {
    const data = await tenantApi.page({ ...query })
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

function openCreate() {
  Object.assign(form, {
    code: '', name: '', plan: 'STANDARD', contactName: '', contactPhone: '',
    adminUsername: 'admin', adminPassword: ''
  })
  formVisible.value = true
}

async function save() {
  if (!form.code || !form.name) return ElMessage.warning('请填写租户编码与名称')
  saving.value = true
  try {
    await tenantApi.create({ ...form })
    ElMessage.success('租户已开通，可直接用该编码登录')
    formVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

async function toggle(row, status) {
  await tenantApi.status(row.id, status)
  ElMessage.success(status === 1 ? '已启用' : '已停用')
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
</style>