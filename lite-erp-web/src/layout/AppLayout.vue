<template>
  <el-container class="layout">
    <el-aside :width="collapsed ? '64px' : '220px'" class="aside">
      <div class="brand" :class="{ mini: collapsed }">
        <img class="logo" :src="logoUrl" alt="LiteERP" />
        <span v-if="!collapsed" class="brand-text">LiteERP</span>
      </div>

      <el-menu
        :default-active="route.path"
        :collapse="collapsed"
        router
        class="menu"
      >
        <el-menu-item index="/dashboard" v-if="userStore.can('menu:dashboard')">
          <el-icon><DataBoard /></el-icon>
          <template #title>经营看板</template>
        </el-menu-item>

        <el-menu-item index="/wf/approvals" v-if="userStore.can('menu:workflow')">
          <el-icon><Stamp /></el-icon>
          <template #title>
            <span class="menu-label">
              <span>审批中心</span>
              <span v-if="pendingCount > 0" class="menu-badge">{{ pendingCount > 99 ? '99+' : pendingCount }}</span>
            </span>
          </template>
        </el-menu-item>

        <el-menu-item index="/system/org" v-if="userStore.can('menu:staff')">
          <el-icon><OfficeBuilding /></el-icon>
          <template #title>组织架构</template>
        </el-menu-item>

        <div class="menu-section" v-if="!collapsed">业务单据</div>

        <el-sub-menu index="md" v-if="userStore.can('menu:masterdata')">
          <template #title>
            <el-icon><Files /></el-icon>
            <span>基础档案</span>
          </template>
          <el-menu-item index="/md/materials">物料档案</el-menu-item>
          <el-menu-item index="/md/customers">客户档案</el-menu-item>
          <el-menu-item index="/md/suppliers">供应商档案</el-menu-item>
          <el-menu-item index="/md/warehouses">仓库档案</el-menu-item>
        </el-sub-menu>

        <el-sub-menu index="pur" v-if="userStore.can('menu:purchase')">
          <template #title>
            <el-icon><ShoppingCart /></el-icon>
            <span>采购管理</span>
          </template>
          <el-menu-item index="/pur/orders">采购订单</el-menu-item>
          <el-menu-item index="/pur/receipts">采购入库</el-menu-item>
          <el-menu-item index="/pur/returns">采购退货</el-menu-item>
        </el-sub-menu>

        <el-sub-menu index="sal" v-if="userStore.can('menu:sales')">
          <template #title>
            <el-icon><Sell /></el-icon>
            <span>销售管理</span>
          </template>
          <el-menu-item index="/sal/orders">销售订单</el-menu-item>
          <el-menu-item index="/sal/shipments">销售出库</el-menu-item>
          <el-menu-item index="/sal/returns">销售退货</el-menu-item>
        </el-sub-menu>

        <el-sub-menu index="inv" v-if="userStore.can('menu:inventory')">
          <template #title>
            <el-icon><Box /></el-icon>
            <span>库存管理</span>
          </template>
          <el-menu-item index="/inv/stocks">库存余额</el-menu-item>
          <el-menu-item index="/inv/batches">批次余量</el-menu-item>
          <el-menu-item index="/inv/txns">出入库流水</el-menu-item>
          <el-menu-item index="/inv/adjustments">库存调整</el-menu-item>
          <el-menu-item index="/inv/transfers">仓库调拨</el-menu-item>
        </el-sub-menu>

        <div class="menu-section" v-if="!collapsed">资金与设置</div>

        <el-sub-menu index="fin" v-if="userStore.can('menu:finance')">
          <template #title>
            <el-icon><Wallet /></el-icon>
            <span>往来账</span>
          </template>
          <el-menu-item index="/fin/arap">应收应付</el-menu-item>
          <el-menu-item index="/fin/settlements">收付款单</el-menu-item>
          <el-menu-item index="/fin/invoices">发票台账</el-menu-item>
          <el-menu-item index="/fin/reports" v-if="userStore.can('rpt:view')">经营报表</el-menu-item>
        </el-sub-menu>

        <el-sub-menu index="sys" v-if="userStore.can('menu:system')">
          <template #title>
            <el-icon><Setting /></el-icon>
            <span>系统设置</span>
          </template>
          <el-menu-item index="/system/users" v-if="userStore.can('sys:user')">用户管理</el-menu-item>
          <el-menu-item index="/system/roles" v-if="userStore.can('sys:role')">角色权限</el-menu-item>
          <el-menu-item index="/wf/definitions" v-if="userStore.can('wf:config')">审批流程</el-menu-item>
          <el-menu-item index="/system/audit" v-if="userStore.can('sys:audit')">审计日志</el-menu-item>
          <el-menu-item index="/system/settings" v-if="userStore.can('sys:setting')">系统设置</el-menu-item>
          <el-menu-item index="/system/cs" v-if="userStore.can('menu:cs')">智能客服</el-menu-item>
          <el-menu-item index="/system/tenants" v-if="userStore.can('sys:tenant')">租户管理</el-menu-item>
        </el-sub-menu>
      </el-menu>
    </el-aside>

    <el-container>
      <el-header class="header">
        <el-icon
          class="collapse-btn"
          role="button"
          tabindex="0"
          :aria-label="collapsed ? '展开侧栏' : '收起侧栏'"
          @click="collapsed = !collapsed"
          @keydown.enter.prevent="collapsed = !collapsed"
          @keydown.space.prevent="collapsed = !collapsed"
        >
          <component :is="collapsed ? 'Expand' : 'Fold'" />
        </el-icon>
        <span class="title">{{ route.meta.title }}</span>
        <div class="spacer"></div>
        <span class="tenant-chip" v-if="userStore.user?.tenantName">
          <el-icon><OfficeBuilding /></el-icon>{{ userStore.user.tenantName }}
        </span>
        <el-dropdown class="pref-dropdown" @command="onDensityCommand">
          <el-button link class="pref-btn">
            <el-icon><Operation /></el-icon>
            <span>{{ densityLabel }}</span>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item
                v-for="d in DENSITIES"
                :key="d.value"
                :command="d.value"
                :class="{ 'is-current': d.value === density }"
              >
                {{ d.label }}
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-dropdown class="pref-dropdown" @command="onThemeCommand">
          <el-button link class="pref-btn">
            <el-icon><component :is="isDark ? 'Moon' : 'Sunny'" /></el-icon>
            <span>{{ themeLabel }}</span>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item
                v-for="t in THEMES"
                :key="t.value"
                :command="t.value"
                :class="{ 'is-current': t.value === theme }"
              >
                {{ t.label }}
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-dropdown class="manual-dropdown" @command="onManualCommand">
          <el-button link class="manual-btn">
            <el-icon><Document /></el-icon>
            <span>使用手册</span>
            <el-icon class="manual-arrow"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="preview">在线预览</el-dropdown-item>
              <el-dropdown-item command="download">下载使用手册</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <span class="header-divider"></span>
        <el-dropdown @command="onCommand">
          <span class="user">
            <span class="avatar">{{ (userStore.user?.realName || userStore.user?.username || 'U').slice(0, 1) }}</span>
            <span class="user-name">{{ userStore.user?.realName || userStore.user?.username }}</span>
            <el-icon class="user-arrow"><ArrowDown /></el-icon>
          </span>
          <template #dropdown>
            <el-dropdown-menu>
              <div class="user-card">
                <div class="user-card__name">{{ userStore.user?.realName || userStore.user?.username }}</div>
                <div class="user-card__meta">
                  <span v-if="userStore.user?.tenantName">账套 {{ userStore.user.tenantName }}</span>
                  <span v-if="userStore.roleNames.length">{{ userStore.roleNames.join(' / ') }}</span>
                </div>
              </div>
              <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </el-header>

      <el-main class="main">
        <div v-if="narrowScreen" class="narrow-tip">
          屏幕较窄，表格会横向滚动。现场收货、发货用移动端更顺手。
          <el-button link type="primary" @click="backToMobile">切到移动端</el-button>
        </div>
        <router-view v-slot="{ Component }">
          <keep-alive :max="6">
            <component :is="Component" />
          </keep-alive>
        </router-view>
      </el-main>
    </el-container>
    <FaqWidget />
  </el-container>
</template>

<script setup>
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '../stores/user'
import { workflowApi } from '../api'
import FaqWidget from '../components/FaqWidget.vue'
import {
  DENSITIES,
  THEMES,
  density,
  theme,
  setDensity,
  setTheme
} from '../composables/useAppearance'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const collapsed = ref(false)
const baseUrl = import.meta.env.BASE_URL
const logoUrl = baseUrl + 'logo.svg'
const pendingCount = ref(0)
let pendingTimer = null

const densityLabel = computed(() => DENSITIES.find((d) => d.value === density.value)?.label || '标准')
const themeLabel = computed(() => THEMES.find((t) => t.value === theme.value)?.label || '跟随系统')
const isDark = computed(() => document.documentElement.dataset.theme === 'dark')

function onDensityCommand(v) {
  setDensity(v)
}

function onThemeCommand(v) {
  setTheme(v)
}

// 侧边栏红点：进系统先拉一次，之后每 60 秒刷新，避免审批堆着没人看
async function refreshPending() {
  if (!userStore.can('menu:workflow')) return
  try {
    pendingCount.value = await workflowApi.pendingCount()
  } catch (e) {
    pendingCount.value = 0
  }
}

onMounted(() => {
  userStore.refresh()
  refreshPending()
  pendingTimer = setInterval(refreshPending, 60000)
})

onUnmounted(() => {
  if (pendingTimer) clearInterval(pendingTimer)
})

// 审批完一单切到别的页面，红点要跟着走，不用等 60 秒轮询
watch(() => route.path, refreshPending)

function onCommand(cmd) {
  if (cmd === 'logout') {
    userStore.logout()
    router.replace('/login')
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

function onManualCommand(cmd) {
  if (cmd === 'preview') {
    openManual()
  } else if (cmd === 'download') {
    downloadManual()
  }
}

// 用户从移动端点了「返回电脑版」才会走到这里；窄屏后台表格必然横向滚动，
// 顶部给一条提示并留一键退回，不硬性拦截。
const narrowScreen = ref(false)
function syncNarrow() {
  narrowScreen.value = window.innerWidth < 768
}
function backToMobile() {
  sessionStorage.removeItem('liteerp_desktop_mode')
  router.push('/m')
}
onMounted(() => {
  syncNarrow()
  window.addEventListener('resize', syncNarrow)
})
onUnmounted(() => window.removeEventListener('resize', syncNarrow))
</script>

<style scoped>
.layout {
  height: 100vh;
}

.narrow-tip {
  margin: 0 0 12px;
  padding: 8px 12px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--lite-text-muted);
  background: var(--lite-surface-2);
  border: 1px solid var(--lite-border);
  border-radius: 8px;
}

.aside {
  background: var(--lite-nav-bg);
  border-right: 1px solid var(--lite-nav-border);
  /* 导航与画布本来就差一档明度，再补一条极淡的投影把边界压实 */
  box-shadow: 4px 0 14px -10px rgba(15, 23, 42, 0.28);
  transition: width 0.2s;
  overflow-x: hidden;
  z-index: 2;
}

.brand {
  height: 56px;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 16px;
  color: var(--lite-nav-brand-text);
  border-bottom: 1px solid var(--lite-nav-border);
}

.brand.mini {
  justify-content: center;
  padding: 0;
}

.logo {
  width: 30px;
  height: 30px;
  border-radius: 9px;
  display: block;
  flex-shrink: 0;
}

.brand-text {
  font-weight: 600;
  letter-spacing: 0.5px;
}

.menu {
  border-right: none;
  background: transparent;
}

/* 展开的子菜单自己带一层白底，会把轨道切成两段白块；跟着轨道走透明 */
.menu :deep(.el-menu--inline),
.menu :deep(.el-sub-menu .el-menu),
.menu :deep(.el-sub-menu .el-menu-item) {
  background: transparent;
}

/* 分组标签：菜单变长后靠它分段，字号压到 11px 不与一级菜单争层级 */
.menu-section {
  padding: 0 16px;
  margin: 12px 0 4px;
  font-size: 11.5px;
  letter-spacing: 0.06em;
  color: var(--lite-nav-section);
  user-select: none;
}

/* 选中项不再整块高亮：浅色底 + 左侧 2px 竖条，菜单多时视线不会被大色块抢走 */
.menu :deep(.el-menu-item) {
  margin: 2px 8px;
  border-radius: 6px;
  color: var(--lite-nav-text);
}

.menu :deep(.el-sub-menu__title) {
  color: var(--lite-nav-text);
}

.menu :deep(.el-menu-item:hover),
.menu :deep(.el-sub-menu__title:hover) {
  background: var(--lite-nav-hover) !important;
  color: var(--lite-nav-text-strong);
}

/* 选中项做成浮起的白药丸：在冷灰轨道上靠明度+投影区分，不靠大色块抢视线 */
.menu :deep(.el-menu-item.is-active) {
  background: var(--lite-nav-active-bg) !important;
  color: var(--lite-nav-active-text);
  font-weight: 500;
  box-shadow: inset 2px 0 0 var(--lite-primary), 0 1px 2px rgba(15, 23, 42, 0.08);
}

.menu :deep(.el-sub-menu.is-active > .el-sub-menu__title) {
  color: var(--lite-nav-text-strong);
}

.menu :deep(.el-menu-item),
.menu :deep(.el-sub-menu__title) {
  height: 44px;
  line-height: 44px;
}

.header {
  height: 56px;
  background: var(--lite-surface);
  border-bottom: 1px solid var(--lite-border);
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 0 18px;
}

.collapse-btn {
  cursor: pointer;
  font-size: 18px;
  color: var(--lite-text-secondary);
  /* 图标 18px，补内边距把可点区域做到 28px */
  width: 28px;
  height: 28px;
  padding: 5px;
  border-radius: 6px;
  box-sizing: border-box;
}

.collapse-btn:hover {
  background: var(--lite-surface-2);
  color: var(--lite-text);
}

.title {
  font-weight: 600;
}

.spacer {
  flex: 1;
}

.pref-dropdown {
  margin-right: 4px;
}

.pref-btn {
  color: var(--lite-text-secondary);
  font-size: 13px;
  gap: 4px;
  height: 28px;
  padding: 0 8px;
  border-radius: 6px;
}

.pref-btn:hover,
.manual-btn:hover {
  background: var(--lite-surface-2);
}

.manual-btn {
  color: var(--lite-primary);
  font-size: 13px;
  height: 28px;
  padding: 0 8px;
  border-radius: 6px;
}

.manual-dropdown {
  margin-right: 16px;
}

.manual-arrow {
  margin-left: 2px;
  font-size: 12px;
}

.tenant-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--lite-surface-2);
  border: 1px solid var(--lite-border);
  color: var(--lite-text-secondary);
  font-size: 12px;
  max-width: 160px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.header-divider {
  width: 1px;
  height: 18px;
  background: var(--lite-border);
  margin: 0 2px;
}

.user {
  cursor: pointer;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px 4px 4px;
  border-radius: 999px;
  color: var(--lite-text);
  transition: background 0.15s;
}

.user:hover {
  background: var(--lite-surface-2);
}

.avatar {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--lite-primary-soft);
  color: var(--lite-primary);
  font-size: 12px;
  font-weight: 600;
  flex-shrink: 0;
}

.user-name {
  font-size: 13px;
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--lite-text-secondary);
}

.user-card {
  padding: 10px 14px 8px;
  min-width: 180px;
}

.user-card__name {
  font-weight: 600;
  color: var(--lite-text);
}

.user-card__meta {
  margin-top: 2px;
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  font-size: 12px;
  color: var(--lite-text-muted);
}

.user-arrow {
  font-size: 12px;
  color: var(--lite-text-muted);
}

.main {
  padding: 0;
  overflow-y: auto;
  background: var(--lite-bg);
}

/* 窄屏优先让位：账套胶囊收起，用户名截断，避免顶栏挤到边界 */
@media (max-width: 1400px) {
  .tenant-chip {
    display: none;
  }
  .user-name {
    max-width: 72px;
  }
}

.menu-label {
  display: flex;
  align-items: center;
  gap: 6px;
}

.menu-badge {
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 9px;
  background: #ef4444;
  color: #fff;
  font-size: 11px;
  line-height: 18px;
  text-align: center;
}
</style>