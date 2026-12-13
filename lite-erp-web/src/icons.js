/**
 * 图标白名单。
 *
 * 之前是 `for (const [k, v] of Object.entries(ElementPlusIconsVue))` 全量注册，
 * 副作用是整个图标包都进产物。这里只登记模板与菜单里真正用到的图标，
 * 新增图标时在 USED_ICONS 里加一行即可（忘了加会显示为空，不会静默报错）。
 */
import {
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  Box,
  ChatDotRound,
  Check,
  Close,
  DataBoard,
  Delete,
  Document,
  Download,
  Edit,
  Expand,
  Files,
  Fold,
  Link,
  Moon,
  OfficeBuilding,
  Operation,
  Plus,
  Printer,
  Refresh,
  Search,
  Sell,
  Setting,
  ShoppingCart,
  Stamp,
  Sunny,
  Upload,
  View,
  Wallet
} from '@element-plus/icons-vue'

const USED_ICONS = {
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  Box,
  ChatDotRound,
  Check,
  Close,
  DataBoard,
  Delete,
  Document,
  Download,
  Edit,
  Expand,
  Files,
  Fold,
  Link,
  Moon,
  OfficeBuilding,
  Operation,
  Plus,
  Printer,
  Refresh,
  Search,
  Sell,
  Setting,
  ShoppingCart,
  Stamp,
  Sunny,
  Upload,
  View,
  Wallet
}

export function registerIcons(app) {
  for (const [name, component] of Object.entries(USED_ICONS)) {
    app.component(name, component)
  }
}

export default USED_ICONS