<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>角色权限</h2>
        <p class="hint">
          按岗位给角色勾权限。改动只影响之后登录的会话——已经登录的人要重新登录才生效，
          因为权限码随 JWT 下发，不为每次请求查库。
        </p>
      </div>
    </div>

    <el-row :gutter="16">
      <el-col :span="6">
        <el-card shadow="never" class="role-card">
          <div class="role-title">角色</div>
          <div
            v-for="r in roles"
            :key="r.id"
            class="role-item"
            :class="{ active: current?.id === r.id }"
            @click="selectRole(r)"
          >
            <div class="role-name">{{ r.name }}</div>
            <div class="role-code">{{ r.code }}</div>
          </div>
        </el-card>
      </el-col>

      <el-col :span="18">
        <el-card shadow="never" v-loading="loading">
          <template #header>
            <span v-if="current">{{ current.name }} 的权限</span>
            <span v-else>请选择左侧角色</span>
            <el-button
              v-if="current"
              type="primary"
              size="small"
              style="float: right"
              :loading="saving"
              @click="save"
            >保存</el-button>
          </template>

          <el-empty v-if="!current" description="选择角色后勾选权限" />
          <div v-else>
            <div v-for="group in grouped" :key="group.module" class="perm-group">
              <div class="group-title">
                {{ group.module }}
                <el-checkbox
                  :model-value="allChecked(group.items)"
                  :indeterminate="someChecked(group.items)"
                  @change="(v) => toggleGroup(group.items, v)"
                >全选</el-checkbox>
              </div>
              <div class="group-body">
                <el-checkbox
                  v-for="p in group.items"
                  :key="p.id"
                  :model-value="checked.includes(p.id)"
                  @change="(v) => toggle(p.id, v)"
                >
                  {{ p.name }}
                  <span class="perm-code">{{ p.code }}</span>
                </el-checkbox>
              </div>
            </div>
            <el-alert
              v-if="current.code === 'ADMIN'"
              type="info"
              :closable="false"
              show-icon
              title="管理员（is_admin=1）不看角色授权，恒有全部权限。这里改的是「带 ADMIN 角色但不是超管」的账号。"
            />
          </div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { roleApi } from '../../api'

const roles = ref([])
const permissions = ref([])
const current = ref(null)
const checked = ref([])
const loading = ref(false)
const saving = ref(false)

const grouped = computed(() => {
  const map = new Map()
  for (const p of permissions.value) {
    const key = p.type === 'MENU' ? '菜单可见性' : p.module
    if (!map.has(key)) map.set(key, [])
    map.get(key).push(p)
  }
  return [...map.entries()].map(([module, items]) => ({ module, items }))
})

function allChecked(items) {
  return items.length > 0 && items.every(i => checked.value.includes(i.id))
}
function someChecked(items) {
  return items.some(i => checked.value.includes(i.id)) && !allChecked(items)
}
function toggle(id, on) {
  if (on) {
    if (!checked.value.includes(id)) checked.value.push(id)
  } else {
    checked.value = checked.value.filter(x => x !== id)
  }
}
function toggleGroup(items, on) {
  const ids = items.map(i => i.id)
  if (on) {
    checked.value = [...new Set([...checked.value, ...ids])]
  } else {
    checked.value = checked.value.filter(x => !ids.includes(x))
  }
}

async function selectRole(role) {
  current.value = role
  loading.value = true
  try {
    checked.value = await roleApi.rolePermissions(role.id)
  } finally {
    loading.value = false
  }
}

async function save() {
  if (!current.value) return
  saving.value = true
  try {
    await roleApi.savePermissions(current.value.id, checked.value)
    ElMessage.success('已保存，当事人重新登录后生效')
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  const [r, p] = await Promise.all([roleApi.list(), roleApi.permissions()])
  roles.value = r
  permissions.value = p
  if (r.length) selectRole(r[0])
})
</script>

<style scoped>
.page {
  padding: 18px;
}
.page-head h2 {
  margin: 0 0 4px;
  font-size: 18px;
}
.hint {
  margin: 0 0 14px;
  color: var(--lite-text-muted);
  font-size: 13px;
}
.role-card {
  min-height: 320px;
}
.role-title {
  font-weight: 600;
  margin-bottom: 10px;
}
.role-item {
  padding: 8px 10px;
  border-radius: 6px;
  cursor: pointer;
  border: 1px solid transparent;
}
.role-item:hover {
  background: #f5f7fa;
}
.role-item.active {
  background: #ecf2ff;
  border-color: var(--lite-primary);
}
.role-name {
  font-size: 14px;
}
.role-code {
  font-size: 12px;
  color: #9aa3b2;
}
.perm-group {
  margin-bottom: 18px;
}
.group-title {
  font-weight: 600;
  font-size: 13px;
  color: #374151;
  margin-bottom: 8px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.group-body {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 18px;
}
.perm-code {
  color: #9aa3b2;
  font-size: 11px;
  margin-left: 4px;
}
</style>