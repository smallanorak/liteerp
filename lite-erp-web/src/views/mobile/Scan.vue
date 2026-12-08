<template>
  <div>
    <div class="m-page-head">
      <div>
        <h1 class="m-page-title">扫码</h1>
        <div class="m-page-sub">物料条码查库存，单据码直达核对页</div>
      </div>
      <span class="m-chip">{{ scanning ? '识别中' : '待扫描' }}</span>
    </div>

    <div class="scan-stage">
      <video v-show="scanning" ref="videoEl" class="scan-video" muted playsinline></video>
      <div v-if="!scanning" class="scan-placeholder">
        <div class="scan-frame">
          <el-icon :size="34"><Camera /></el-icon>
        </div>
        <strong>把条码放进框内</strong>
        <span>摄像头需 HTTPS；没有摄像头时用扫码枪或手输</span>
      </div>
      <div v-if="scanning" class="scan-line"></div>
    </div>

    <div class="scan-actions">
      <button v-if="!scanning" class="m-btn primary block" type="button" :disabled="starting" @click="startCamera">
        {{ starting ? '正在打开摄像头…' : '打开摄像头扫码' }}
      </button>
      <button v-else class="m-btn danger block" type="button" @click="stopCamera">停止扫码</button>
      <label class="m-btn file-btn">
        从相册识别
        <input type="file" accept="image/*" capture="environment" @change="scanFile" />
      </label>
    </div>

    <div v-if="cameraError" class="scan-error">{{ cameraError }}</div>

    <div class="m-section">
      <div class="m-section-title">手动输入</div>
      <div class="m-search">
        <el-input
          v-model="manualCode"
          size="large"
          placeholder="物料条码 / 单据号"
          clearable
          @keyup.enter="submitManual"
        />
        <el-button type="primary" size="large" @click="submitManual">识别</el-button>
      </div>
      <div class="m-hint">硬件扫码枪按键盘输入，回车即识别；摄像头不可用时这条路径始终可用。</div>
    </div>

    <div v-if="recent.length" class="m-section">
      <div class="m-section-title">最近扫描</div>
      <button v-for="item in recent" :key="item.at + item.code" class="recent-row" type="button" @click="handleCode(item.code)">
        <span>
          <strong>{{ item.code }}</strong>
          <small>{{ item.label }} · {{ item.time }}</small>
        </span>
        <span class="recent-arrow">›</span>
      </button>
    </div>
  </div>
</template>

<script setup>
import { onBeforeUnmount, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Camera } from '@element-plus/icons-vue'
import { materialApi } from '../../api'

const router = useRouter()
const videoEl = ref(null)
const scanning = ref(false)
const starting = ref(false)
const cameraError = ref('')
const manualCode = ref('')
const recent = ref(loadRecent())

let reader = null
let controls = null

function loadRecent() {
  try {
    return JSON.parse(localStorage.getItem('liteerp_mobile_scans') || '[]')
  } catch {
    return []
  }
}

function saveRecent(code, label) {
  const item = {
    code,
    label,
    at: Date.now(),
    time: new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
  }
  recent.value = [item, ...recent.value.filter((x) => x.code !== code)].slice(0, 5)
  localStorage.setItem('liteerp_mobile_scans', JSON.stringify(recent.value))
}

async function startCamera() {
  cameraError.value = ''
  starting.value = true
  try {
    const { BrowserMultiFormatReader } = await import('@zxing/browser')
    reader = new BrowserMultiFormatReader()
    scanning.value = true
    await new Promise((resolve) => requestAnimationFrame(resolve))
    controls = await reader.decodeFromVideoDevice(undefined, videoEl.value, (result) => {
      if (!result) return
      const text = result.getText()
      stopCamera()
      handleCode(text)
    })
  } catch (e) {
    scanning.value = false
    cameraError.value = browserMessage(e)
  } finally {
    starting.value = false
  }
}

function browserMessage(e) {
  const name = e?.name || ''
  if (name === 'NotAllowedError') return '摄像头权限被拒绝，请到浏览器设置里允许，或改用手输/扫码枪。'
  if (name === 'NotFoundError') return '没有找到可用摄像头，请改用手输/扫码枪。'
  if (location.protocol !== 'https:' && location.hostname !== 'localhost') {
    return '当前不是 HTTPS，浏览器不允许调用摄像头，请改用手输/扫码枪。'
  }
  return '摄像头打开失败，请改用手输/扫码枪。'
}

function stopCamera() {
  if (controls) {
    controls.stop()
    controls = null
  }
  if (reader) {
    reader = null
  }
  scanning.value = false
}

async function scanFile(event) {
  const file = event.target.files?.[0]
  event.target.value = ''
  if (!file) return
  const url = URL.createObjectURL(file)
  try {
    const { BrowserMultiFormatReader } = await import('@zxing/browser')
    const result = await new BrowserMultiFormatReader().decodeFromImageUrl(url)
    handleCode(result.getText())
  } catch {
    ElMessage.error('图片里没有识别到条码，换一张或手动输入')
  } finally {
    URL.revokeObjectURL(url)
  }
}

function submitManual() {
  const code = manualCode.value.trim()
  if (!code) {
    ElMessage.warning('请输入条码或单据号')
    return
  }
  handleCode(code)
}

async function handleCode(raw) {
  const code = String(raw || '').trim()
  if (!code) return
  const doc = parseDocCode(code)
  if (doc) {
    saveRecent(code, doc.label)
    manualCode.value = ''
    router.push(doc.path)
    return
  }

  try {
    const list = (await materialApi.search(code, 20)) || []
    const exact = list.find((m) => m.barcode === code || m.code === code) || (list.length === 1 ? list[0] : null)
    if (!exact) {
      ElMessage.error('没有匹配到物料，请确认条码或改用编码查询')
      return
    }
    saveRecent(code, `物料 ${exact.code}`)
    manualCode.value = ''
    router.push({ path: '/m/stock', query: { keyword: exact.code } })
  } catch {
    ElMessage.error('条码识别失败，请重试')
  }
}

function parseDocCode(code) {
  const patterns = [
    { re: /^(?:doc:)?PUR_RECEIPT:(\d+)$/i, path: (id) => `/m/receive/${id}`, label: '收货单' },
    { re: /^(?:doc:)?SAL_SHIPMENT:(\d+)$/i, path: (id) => `/m/ship/${id}`, label: '发货单' }
  ]
  for (const p of patterns) {
    const match = code.match(p.re)
    if (match) {
      return { path: p.path(match[1]), label: p.label }
    }
  }
  return null
}

onBeforeUnmount(stopCamera)
</script>

<style scoped>
.scan-stage {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 260px;
  overflow: hidden;
  background: #111827;
  border-radius: 16px;
}

.scan-video {
  width: 100%;
  height: 300px;
  object-fit: cover;
}

.scan-placeholder {
  display: flex;
  flex-direction: column;
  gap: 8px;
  align-items: center;
  padding: 28px 20px;
  color: #d7deea;
  text-align: center;
}

.scan-placeholder strong {
  font-size: 16px;
}

.scan-placeholder span {
  max-width: 290px;
  color: #9aa6b8;
  font-size: 12px;
  line-height: 1.6;
}

.scan-frame {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 104px;
  height: 104px;
  border: 1px dashed #5d6b80;
  border-radius: 14px;
}

.scan-line {
  position: absolute;
  right: 12%;
  left: 12%;
  height: 2px;
  background: #6ea0ff;
  box-shadow: 0 0 10px #6ea0ff;
  animation: scan 2s ease-in-out infinite;
}

@keyframes scan {
  0%, 100% { top: 22%; }
  50% { top: 78%; }
}

.scan-actions {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  margin-top: 10px;
}

.file-btn {
  position: relative;
  overflow: hidden;
}

.file-btn input {
  position: absolute;
  inset: 0;
  opacity: 0;
  cursor: pointer;
}

.scan-error {
  margin-top: 10px;
  padding: 10px 12px;
  color: #b42318;
  background: #fef3f2;
  border-radius: 10px;
  font-size: 12px;
  line-height: 1.6;
}

.recent-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  padding: 11px 0;
  background: transparent;
  border: 0;
  border-bottom: 1px dashed #eef1f6;
  text-align: left;
  cursor: pointer;
}

.recent-row strong {
  display: block;
  color: #344054;
  font-size: 13px;
}

.recent-row small {
  display: block;
  margin-top: 3px;
  color: #9aa3b2;
  font-size: 11px;
}

.recent-arrow {
  color: #9aa3b2;
  font-size: 20px;
}
</style>
