<template>
  <div class="mobile-shell">
    <main class="mobile-main">
      <router-view />
    </main>

    <nav class="mobile-nav" aria-label="移动端导航">
      <router-link
        v-for="item in navItems"
        :key="item.path"
        :to="item.path"
        class="mobile-nav-item"
        :class="{ active: isActive(item.path) }"
      >
        <el-icon :size="20"><component :is="item.icon" /></el-icon>
        <span>{{ item.label }}</span>
        <span v-if="item.path === '/m/tasks' && mobile.taskCount > 0" class="mobile-nav-badge">
          {{ mobile.taskCount > 99 ? '99+' : mobile.taskCount }}
        </span>
      </router-link>
    </nav>
  </div>
</template>

<script setup>
import { onMounted, watch } from 'vue'
import { useRoute } from 'vue-router'
import { Camera, Goods, HomeFilled, Tickets, User } from '@element-plus/icons-vue'
import { useMobileStore } from '../stores/mobile'
import '../styles/mobile.css'

const route = useRoute()
const mobile = useMobileStore()

const navItems = [
  { path: '/m', label: '首页', icon: HomeFilled },
  { path: '/m/stock', label: '库存', icon: Goods },
  { path: '/m/scan', label: '扫码', icon: Camera },
  { path: '/m/tasks', label: '待办', icon: Tickets },
  { path: '/m/me', label: '我的', icon: User }
]

function isActive(path) {
  if (path === '/m') return route.path === '/m'
  return route.path === path || route.path.startsWith(`${path}/`)
}

onMounted(() => {
  mobile.refreshBadges()
})

// 路由变化后刷新一次角标；不轮询，节省现场流量
watch(() => route.fullPath, () => {
  setTimeout(() => mobile.refreshBadges(), 300)
})
</script>

<style scoped>
.mobile-nav {
  position: fixed;
  z-index: 1800;
  right: 0;
  bottom: 0;
  left: 0;
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  max-width: 560px;
  margin: 0 auto;
  padding: 6px 4px calc(6px + env(safe-area-inset-bottom));
  background: rgba(255, 255, 255, 0.96);
  border-top: 1px solid #e8ecf3;
  box-shadow: 0 -4px 18px rgba(16, 24, 40, 0.06);
  backdrop-filter: blur(10px);
}

.mobile-nav-item {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 3px;
  align-items: center;
  justify-content: center;
  min-height: 52px;
  color: #7c8799;
  font-size: 11px;
  text-decoration: none;
  border-radius: 10px;
}

.mobile-nav-item.active {
  color: #2f6df6;
  font-weight: 650;
  background: #eef4ff;
}

.mobile-nav-badge {
  position: absolute;
  top: 4px;
  left: calc(50% + 8px);
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 999px;
  background: #f04438;
  color: #fff;
  font-size: 10px;
  line-height: 16px;
  text-align: center;
}
</style>
