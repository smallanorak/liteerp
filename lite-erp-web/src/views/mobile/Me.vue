<template>
  <div>
    <div class="m-page-head">
      <div>
        <h1 class="m-page-title">我的</h1>
        <div class="m-page-sub">账号、密码与使用入口</div>
      </div>
    </div>

    <div class="profile-card">
      <div class="profile-avatar">{{ initial }}</div>
      <div class="profile-main">
        <strong>{{ user?.realName || user?.username || '未登录' }}</strong>
        <span>{{ user?.username }}{{ user?.tenantName ? ` · ${user.tenantName}` : '' }}</span>
        <div class="profile-roles">
          <span v-for="role in userStore.roleNames" :key="role" class="m-chip">{{ role }}</span>
          <span v-if="!userStore.roleNames.length" class="m-chip">成员</span>
        </div>
      </div>
    </div>

    <div class="m-section">
      <div class="m-section-title">账号与安全</div>
      <button class="m-card menu-row" type="button" @click="openPassword">
        <span>
          <strong>修改密码</strong>
          <small>改完立即生效，下次登录用新密码</small>
        </span>
        <span class="menu-arrow">›</span>
      </button>
    </div>

    <div class="m-section">
      <div class="m-section-title">帮助</div>
      <button class="m-card menu-row" type="button" @click="openManual">
        <span>
          <strong>使用手册</strong>
          <small>在浏览器新标签查看完整说明</small>
        </span>
        <span class="menu-arrow">›</span>
      </button>
      <button class="m-card menu-row" type="button" @click="downloadManual">
        <span>
          <strong>下载使用手册</strong>
          <small>保存为 HTML，可离线查看</small>
        </span>
        <span class="menu-arrow">›</span>
      </button>
      <button class="m-card menu-row" type="button" @click="toDesktop">
        <span>
          <strong>返回电脑版</strong>
          <small>完整后台功能，建议大屏使用</small>
        </span>
        <span class="menu-arrow">›</span>
      </button>
    </div>

    <button class="logout-btn" type="button" @click="logout">退出登录</button>
    <div class="version">LiteERP 移动端 · 现场作业模式</div>

    <el-dialog v-model="passwordVisible" title="修改密码" width="92%" align-center append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="当前密码">
          <el-input v-model="passwordForm.oldPassword" type="password" show-password autocomplete="current-password" />
        </el-form-item>
        <el-form-item label="新密码">
          <el-input v-model="passwordForm.newPassword" type="password" show-password autocomplete="new-password" placeholder="至少 6 位" />
        </el-form-item>
        <el-form-item label="确认新密码">
          <el-input v-model="passwordForm.confirmPassword" type="password" show-password autocomplete="new-password" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="passwordVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="changePassword">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { authApi } from '../../api'
import { useUserStore } from '../../stores/user'

const router = useRouter()
const userStore = useUserStore()
const baseUrl = import.meta.env.BASE_URL
const user = computed(() => userStore.user)
const initial = computed(() => String(user.value?.realName || user.value?.username || 'U').slice(0, 1).toUpperCase())

const passwordVisible = ref(false)
const saving = ref(false)
const passwordForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

/** 手机上主动看电脑版：打一个会话标记，路由守卫这次不再把人送回 /m */
function toDesktop() {
  sessionStorage.setItem('liteerp_desktop_mode', '1')
  router.push('/')
}

function openPassword() {
  passwordForm.oldPassword = ''
  passwordForm.newPassword = ''
  passwordForm.confirmPassword = ''
  passwordVisible.value = true
}

async function changePassword() {
  if (!passwordForm.oldPassword) {
    ElMessage.warning('请输入当前密码')
    return
  }
  if (String(passwordForm.newPassword).length < 6) {
    ElMessage.warning('新密码至少 6 位')
    return
  }
  if (passwordForm.newPassword !== passwordForm.confirmPassword) {
    ElMessage.warning('两次输入的新密码不一致')
    return
  }
  saving.value = true
  try {
    await authApi.changePassword({
      oldPassword: passwordForm.oldPassword,
      newPassword: passwordForm.newPassword
    })
    userStore.markPasswordChanged()
    passwordVisible.value = false
    ElMessage.success('密码已修改')
  } finally {
    saving.value = false
  }
}

function openManual() {
  window.open(baseUrl + 'manual.html', '_blank')
}

function downloadManual() {
  const link = document.createElement('a')
  link.href = baseUrl + 'manual.html'
  link.download = 'LiteERP使用手册.html'
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
}

async function logout() {
  try {
    await ElMessageBox.confirm('退出当前账号？已勾选的核对状态不会保存。', '退出登录', {
      confirmButtonText: '退出',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch {
    return
  }
  userStore.logout()
  router.replace('/login')
}
</script>

<style scoped>
.profile-card {
  display: flex;
  gap: 14px;
  align-items: center;
  padding: 18px 16px;
  color: #fff;
  background: linear-gradient(135deg, #25324a, #384766);
  border-radius: 14px;
}

.profile-avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 auto;
  width: 52px;
  height: 52px;
  background: rgba(255, 255, 255, 0.16);
  border-radius: 50%;
  font-size: 24px;
  font-weight: 700;
}

.profile-main {
  min-width: 0;
}

.profile-main strong {
  display: block;
  font-size: 17px;
}

.profile-main > span {
  display: block;
  margin-top: 3px;
  color: rgba(255, 255, 255, 0.7);
  font-size: 12px;
}

.profile-roles {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-top: 6px;
}

.menu-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  text-align: left;
  cursor: pointer;
}

.menu-row strong {
  display: block;
  color: #344054;
  font-size: 14px;
}

.menu-row small {
  display: block;
  margin-top: 3px;
  color: #9aa3b2;
  font-size: 11px;
}

.menu-arrow {
  color: #9aa3b2;
  font-size: 20px;
}

.logout-btn {
  width: 100%;
  min-height: 46px;
  margin-top: 18px;
  color: #d94a4a;
  background: #fff;
  border: 1px solid #f3d0d0;
  border-radius: 12px;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
}

.version {
  margin: 18px 0 6px;
  color: #a5adbb;
  font-size: 11px;
  text-align: center;
}
</style>
