import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { authApi } from '../api'

/** 后端给的是角色编码，界面上换成中文，免得顶栏出现 ADMIN 这种字眼 */
const ROLE_LABELS = {
  ADMIN: '管理员',
  MANAGER: '经理',
  SALES: '销售',
  PURCHASE: '采购',
  WAREHOUSE: '仓管',
  FINANCE: '财务',
  VIEWER: '只读'
}

function roleLabel(code) {
  return ROLE_LABELS[code] || code
}

export const useUserStore = defineStore('user', () => {
  const token = ref(localStorage.getItem('liteerp_token') || '')
  const user = ref(JSON.parse(localStorage.getItem('liteerp_user') || 'null'))

  const isLoggedIn = computed(() => !!token.value)
  const isAdmin = computed(() => user.value?.admin === true)
  const permissions = computed(() => user.value?.permissions || [])
  const roleNames = computed(() => (user.value?.roles || []).map(roleLabel))

  /**
   * 是否拥有某权限码。admin 恒为 true（后端登录时已注入全量权限码，
   * 这里只是兜底：万一 token 是老版本签发的、没有 perms 字段）。
   */
  function can(code) {
    if (isAdmin.value) return true
    return permissions.value.includes(code)
  }

  /** 拥有任意一个权限码即通过，用于"多个角色都能进"的页面 */
  function canAny(codes) {
    if (isAdmin.value) return true
    return codes.some(c => permissions.value.includes(c))
  }

  async function login(payload) {
    const data = await authApi.login(payload)
    token.value = data.token
    user.value = data.user
    localStorage.setItem('liteerp_token', data.token)
    localStorage.setItem('liteerp_user', JSON.stringify(data.user))
    return data
  }

  async function refresh() {
    if (!token.value) return
    try {
      user.value = await authApi.me()
      localStorage.setItem('liteerp_user', JSON.stringify(user.value))
    } catch (e) {
      logout()
    }
  }

  function logout() {
    token.value = ''
    user.value = null
    localStorage.removeItem('liteerp_token')
    localStorage.removeItem('liteerp_user')
  }

  /** 改密成功后清掉标记，避免刷新页面又被弹一次 */
  function markPasswordChanged() {
    if (!user.value) return
    user.value = { ...user.value, mustChangePassword: false }
    localStorage.setItem('liteerp_user', JSON.stringify(user.value))
  }

  return { token, user, isLoggedIn, isAdmin, permissions, roleNames, can, canAny, login, refresh, logout, markPasswordChanged }
})