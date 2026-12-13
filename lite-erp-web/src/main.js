import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
// Element 的暗色变量必须先加载，theme.css 才能盖在它上面
import 'element-plus/theme-chalk/dark/css-vars.css'
import './styles/theme.css'
import './styles/global.css'
import { initAppearance } from './composables/useAppearance'

// 全量引入 Element Plus 会把 1.2 MB 的组件库塞进首屏。
// 组件由 unplugin-vue-components 按需引入（见 vite.config.js）；
// 这里只补那些以函数方式调用的组件样式 —— 它们不出现在模板里，解析器扫不到。
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/message-box/style/css'
import 'element-plus/es/components/notification/style/css'
import 'element-plus/es/components/loading/style/css'

// 图标按白名单注册：全量注册会把 2000+ 个图标打进产物
import { registerIcons } from './icons'

const app = createApp(App)

initAppearance()
registerIcons(app)

app.use(createPinia())
app.use(router)
app.mount('#app')