import { reactive } from 'vue'

const KEY_PREFIX = 'lite-cols:'

/**
 * 列表页列显隐偏好：按页面 key 存 localStorage，只记被隐藏的列，默认全显。
 * 用法：
 *   const colPrefs = useColumnPrefs('pur-orders', ['单号', '供应商', ...])
 *   模板列上加 v-if="colPrefs.showCol('单号')"
 */
export function useColumnPrefs(pageKey, labels) {
  let hiddenList = []
  try {
    const raw = localStorage.getItem(KEY_PREFIX + pageKey)
    if (raw) {
      const arr = JSON.parse(raw)
      if (Array.isArray(arr)) hiddenList = arr.filter((x) => typeof x === 'string')
    }
  } catch {
    hiddenList = []
  }

  const visible = reactive({})
  labels.forEach((label) => {
    visible[label] = !hiddenList.includes(label)
  })

  const persist = () => {
    const hidden = labels.filter((label) => visible[label] === false)
    try {
      if (hidden.length) localStorage.setItem(KEY_PREFIX + pageKey, JSON.stringify(hidden))
      else localStorage.removeItem(KEY_PREFIX + pageKey)
    } catch {
      /* 隐私模式下写不进去就算了，不影响当前会话 */
    }
  }

  const showCol = (label) => (label in visible ? visible[label] !== false : true)
  const toggle = (label) => {
    if (!(label in visible)) return
    visible[label] = !visible[label]
    persist()
  }
  const reset = () => {
    labels.forEach((label) => {
      visible[label] = true
    })
    try {
      localStorage.removeItem(KEY_PREFIX + pageKey)
    } catch {
      /* ignore */
    }
  }

  return { pageKey, columns: labels, visible, showCol, toggle, reset }
}