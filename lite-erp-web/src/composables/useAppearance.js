import { ref } from 'vue'

const DENSITY_KEY = 'lite-density'
const THEME_KEY = 'lite-theme'

export const DENSITIES = [
  { value: 'compact', label: '紧凑' },
  { value: 'standard', label: '标准' },
  { value: 'loose', label: '宽松' }
]

export const THEMES = [
  { value: 'system', label: '跟随系统' },
  { value: 'light', label: '浅色' },
  { value: 'dark', label: '深色' }
]

export const density = ref('standard')
export const theme = ref('system')
/** 当前实际是不是深色（选了「跟随系统」时由系统决定），图表等需要在运行时取色的地方读这个 */
export const isDarkNow = ref(false)

const media = typeof window !== 'undefined' ? window.matchMedia('(prefers-color-scheme: dark)') : null

function isDark(value) {
  if (value === 'dark') return true
  if (value === 'light') return false
  return !!media?.matches
}

/** 只改 documentElement 上的两个 data 属性，样式全部由 theme.css 里的变量接住 */
export function applyDensity(value) {
  document.documentElement.dataset.density = value
}

export function applyTheme(value) {
  const dark = isDark(value)
  const root = document.documentElement
  root.dataset.theme = dark ? 'dark' : 'light'
  // Element Plus 的暗色样式挂在 .dark 上，两个都要给
  root.classList.toggle('dark', dark)
  isDarkNow.value = dark
}

export function setDensity(value) {
  density.value = value
  localStorage.setItem(DENSITY_KEY, value)
  applyDensity(value)
}

export function setTheme(value) {
  theme.value = value
  localStorage.setItem(THEME_KEY, value)
  applyTheme(value)
}

/** 应用启动时调用一次：先应用再挂载，避免亮色闪一下 */
export function initAppearance() {
  const savedDensity = localStorage.getItem(DENSITY_KEY)
  density.value = DENSITIES.some((d) => d.value === savedDensity) ? savedDensity : 'standard'
  applyDensity(density.value)

  const savedTheme = localStorage.getItem(THEME_KEY)
  theme.value = THEMES.some((t) => t.value === savedTheme) ? savedTheme : 'system'
  applyTheme(theme.value)

  // 选了「跟随系统」时，用户改系统主题要实时跟
  media?.addEventListener?.('change', () => {
    if (theme.value === 'system') applyTheme('system')
  })
}