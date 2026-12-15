<template>
  <div class="login-page">
    <!-- 左：品牌区，讲清楚这是什么、能干什么，不放表单 -->
    <section class="brand-pane">
      <div class="brand-top">
        <img class="logo" :src="logoUrl" alt="LiteERP" />
        <span class="brand-name">LiteERP</span>
      </div>

      <div class="brand-copy">
        <h1>把采购、库存、销售、往来账<br />收进一套账里</h1>
        <p>中小企业轻量进销存，开源、可自建、单据全程可追溯。</p>
        <ul>
          <li><strong>进销存一体</strong>：订单 → 出入库 → 往来账，每一步都能回到原始单据</li>
          <li><strong>审批可追溯</strong>：谁改的、什么时候改的，审计日志里都有</li>
          <li><strong>多账套隔离</strong>：一套系统服务多家公司，数据互不可见</li>
        </ul>
      </div>

      <div class="brand-foot">
        <span>在线演示：demo / Demo@2026（只读）</span>
        <span class="dot"></span>
        <span>开源 MIT</span>
      </div>
    </section>

    <!-- 右：表单区 -->
    <section class="form-pane">
      <div class="form-inner">
        <div class="form-head">
          <img class="logo-sm" :src="logoUrl" alt="LiteERP" />
          <h2>登录到 LiteERP</h2>
          <p class="muted">使用企业账号登录，忘记密码联系管理员重置</p>
        </div>

        <el-form :model="form" :rules="rules" ref="formRef" @submit.prevent="submit" label-position="top">
          <el-form-item label="账号" prop="username">
            <el-input v-model="form.username" size="large" placeholder="admin" autocomplete="username" />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input
              v-model="form.password"
              size="large"
              type="password"
              show-password
              placeholder="请输入密码"
              autocomplete="current-password"
              @keyup.enter="submit"
            />
          </el-form-item>
          <el-form-item label="账套编码（单账套可留空）">
            <el-input v-model="form.tenantCode" size="large" placeholder="demo" clearable />
          </el-form-item>
          <el-button type="primary" size="large" class="submit-btn" :loading="loading" @click="submit">
            登 录
          </el-button>
        </el-form>

        <div class="tip muted">
          同名账号在不同账套重复时，填账套编码区分。
        </div>
      </div>
    </section>

    <!-- 首次登录强制改密：初始管理员用默认或随机口令时出现，不保存就不让进 -->
    <el-dialog
      v-model="pwdVisible"
      title="首次登录，请设置新密码"
      width="420px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
      :show-close="false"
    >
      <p class="muted" style="margin-top: 0">
        当前使用的是初始口令，为了账套安全，请先改成只有你知道的密码。
      </p>
      <el-form :model="pwdForm" :rules="pwdRules" ref="pwdFormRef" label-position="top">
        <el-form-item label="新密码" prop="newPassword">
          <el-input v-model="pwdForm.newPassword" type="password" show-password placeholder="至少 8 位" />
        </el-form-item>
        <el-form-item label="确认新密码" prop="confirm">
          <el-input v-model="pwdForm.confirm" type="password" show-password placeholder="再输入一次" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button type="primary" :loading="pwdSaving" @click="savePassword">保存并进入</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { useUserStore } from '../stores/user'
import { authApi } from '../api'
import { ElMessage } from 'element-plus'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const logoUrl = import.meta.env.BASE_URL + 'logo.svg'

const formRef = ref()
const loading = ref(false)
// 不再预填 admin/admin123：把默认口令印在输入框里，等于把"没改密码"变成常态
const form = reactive({ username: '', password: '', tenantCode: '' })
const rules = {
  username: [{ required: true, message: '请输入账号', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

const pwdVisible = ref(false)
const pwdSaving = ref(false)
const pwdFormRef = ref()
const pwdForm = reactive({ newPassword: '', confirm: '' })
const pwdRules = {
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 8, message: '至少 8 位', trigger: 'blur' }
  ],
  confirm: [
    { required: true, message: '请再输入一次', trigger: 'blur' },
    {
      validator: (rule, value, callback) => {
        if (value !== pwdForm.newPassword) callback(new Error('两次输入不一致'))
        else callback()
      },
      trigger: 'blur'
    }
  ]
}

function enter() {
  router.replace(route.query.redirect || '/dashboard')
}

async function submit() {
  if (!formRef.value) return
  await formRef.value.validate(async (valid) => {
    if (!valid) return
    loading.value = true
    try {
      const data = await userStore.login({
        username: form.username.trim(),
        password: form.password,
        tenantCode: form.tenantCode.trim() || undefined
      })
      if (data.user?.mustChangePassword) {
        pwdVisible.value = true
        return
      }
      ElMessage.success('登录成功')
      enter()
    } catch (e) {
      // 错误提示已由拦截器统一处理
    } finally {
      loading.value = false
    }
  })
}

async function savePassword() {
  if (!pwdFormRef.value) return
  await pwdFormRef.value.validate(async (valid) => {
    if (!valid) return
    pwdSaving.value = true
    try {
      await authApi.changePassword({
        oldPassword: form.password,
        newPassword: pwdForm.newPassword
      })
      userStore.markPasswordChanged()
      pwdVisible.value = false
      ElMessage.success('密码已更新')
      enter()
    } finally {
      pwdSaving.value = false
    }
  })
}
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  display: grid;
  grid-template-columns: minmax(420px, 46%) 1fr;
  background: var(--lite-surface);
}

/* ---------- 左：品牌区 ---------- */
.brand-pane {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: 48px 56px;
  color: var(--lite-text);
  background:
    radial-gradient(90% 80% at 0% 0%, rgba(59, 130, 246, 0.12) 0%, transparent 60%),
    radial-gradient(70% 70% at 100% 100%, rgba(29, 78, 216, 0.08) 0%, transparent 65%),
    linear-gradient(160deg, #fbfdff 0%, #f4f8ff 60%, #eef4ff 100%);
  border-right: 1px solid var(--lite-border);
  overflow: hidden;
}

/* 深色下品牌区跟着转深，否则左边白右边黑，割裂 */
:global(html[data-theme='dark']) .brand-pane {
  background:
    radial-gradient(90% 80% at 0% 0%, rgba(59, 130, 246, 0.22) 0%, transparent 60%),
    radial-gradient(70% 70% at 100% 100%, rgba(29, 78, 216, 0.2) 0%, transparent 65%),
    linear-gradient(160deg, #0e1728 0%, #111c33 60%, #0b1220 100%);
}

/* 细网格，避免大面积纯色显得空 */
.brand-pane::after {
  content: '';
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(15, 23, 42, 0.05) 1px, transparent 1px),
    linear-gradient(90deg, rgba(15, 23, 42, 0.05) 1px, transparent 1px);
  background-size: 40px 40px;
  mask-image: radial-gradient(120% 90% at 30% 20%, #000 0%, transparent 75%);
  pointer-events: none;
}

.brand-top {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
}

.logo {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: block;
}

.brand-name {
  font-size: 17px;
  font-weight: 600;
  letter-spacing: 0.3px;
}

.brand-copy {
  position: relative;
  max-width: 440px;
}

.brand-copy h1 {
  margin: 0 0 14px;
  font-size: 32px;
  line-height: 1.32;
  font-weight: 600;
  letter-spacing: 0.2px;
}

.brand-copy p {
  margin: 0 0 26px;
  color: var(--lite-text-secondary);
  font-size: 15px;
}

.brand-copy ul {
  margin: 0;
  padding: 0;
  list-style: none;
  display: grid;
  gap: 14px;
}

.brand-copy li {
  position: relative;
  padding-left: 22px;
  font-size: 13.5px;
  line-height: 1.7;
  color: var(--lite-text-secondary);
}

.brand-copy li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 8px;
  width: 8px;
  height: 8px;
  border-radius: 2px;
  background: var(--lite-primary);
}

.brand-copy strong {
  color: var(--lite-text);
  font-weight: 600;
}

.brand-foot {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
  color: var(--lite-text-muted);
}

.brand-foot .dot {
  width: 3px;
  height: 3px;
  border-radius: 50%;
  background: var(--lite-border-strong);
}

/* ---------- 右：表单区 ---------- */
.form-pane {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px 24px;
  background: var(--lite-bg);
}

/* 琛ㄥ崟钀藉湪鐏板簳涓婁細鏄惧緱椋橈紝缁欎竴寮犲崱鎶婂畠鍘嬩綇 */
.form-inner {
  width: 100%;
  max-width: 380px;
  padding: 30px 28px 26px;
  background: var(--lite-surface);
  border: 1px solid var(--lite-border);
  border-radius: 16px;
  box-shadow:
    0 1px 2px rgba(15, 23, 42, 0.04),
    0 16px 36px -18px rgba(15, 23, 42, 0.18);
}

:global(html[data-theme='dark']) .form-inner {
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.04);
}

.form-head {
  margin-bottom: 22px;
}

.logo-sm {
  display: none;
  width: 30px;
  height: 30px;
  border-radius: 9px;
  margin-bottom: 12px;
}

.form-head h2 {
  margin: 0 0 6px;
  font-size: 23px;
  font-weight: 600;
  letter-spacing: -0.01em;
}

.form-head p {
  margin: 0;
}

.submit-btn {
  width: 100%;
  margin-top: 6px;
}

.tip {
  margin-top: 18px;
  line-height: 1.6;
}

@media (max-width: 900px) {
  .login-page {
    grid-template-columns: 1fr;
  }
  .brand-pane {
    display: none;
  }
  .logo-sm {
    display: block;
  }
}
</style>
