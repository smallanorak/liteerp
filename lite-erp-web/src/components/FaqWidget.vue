<template>
  <div v-if="available" class="faq-root" :style="rootStyle" ref="rootEl">
    <!-- 智能问答面板 -->
    <transition name="faq-pop">
      <div v-if="panelOpen" class="faq-panel" :class="{ flip: panelFlip }">
        <div class="faq-panel-head">
          <span class="faq-panel-title">{{ assistantTitle }}</span>
          <el-icon class="faq-close" @click="panelOpen = false"><Close /></el-icon>
        </div>

        <div ref="msgBox" class="faq-messages">
          <div v-for="m in messages" :key="m.id" class="msg" :class="m.role">
            <div class="bubble">{{ m.content }}</div>
            <div v-if="m.role === 'assistant' && m.traceId && !m.rated" class="fb">
              <span @click="feedback(m, true)">有用</span>
              <span @click="feedback(m, false)">无用</span>
            </div>
          </div>
          <div v-if="typing" class="msg assistant"><div class="bubble typing">…</div></div>
        </div>

        <div v-if="messages.length <= 1" class="faq-quick">
          <span v-for="q in quick" :key="q" @click="send(q)">{{ q }}</span>
        </div>

        <div class="faq-input">
          <textarea
            v-model="draft"
            rows="1"
            placeholder="输入你的问题，回车发送"
            @keydown.enter.exact.prevent="send()"
          ></textarea>
          <el-icon class="faq-send" :class="{ disabled: busy }" @click="send()"><Promotion /></el-icon>
        </div>
      </div>
    </transition>

    <!-- 意见反馈面板 -->
    <transition name="faq-pop">
      <div v-if="feedbackOpen" class="faq-panel faq-feedback-panel" :class="{ flip: panelFlip }">
        <div class="faq-panel-head">
          <span class="faq-panel-title">意见反馈</span>
          <el-icon class="faq-close" @click="feedbackOpen = false"><Close /></el-icon>
        </div>

        <div class="feedback-body">
          <label class="fb-label">反馈类型</label>
          <select v-model="feedbackType" class="fb-select">
            <option value="bug">问题反馈</option>
            <option value="suggestion">功能建议</option>
            <option value="other">其他</option>
          </select>

          <label class="fb-label">反馈内容</label>
          <textarea
            v-model="feedbackContent"
            class="fb-textarea"
            rows="5"
            maxlength="2000"
            placeholder="请描述你遇到的问题或建议，尽量具体"
          ></textarea>

          <label class="fb-label">联系方式（选填）</label>
          <input
            v-model="feedbackContact"
            class="fb-input"
            maxlength="200"
            placeholder="邮箱或微信号，便于我们联系你"
          >
        </div>

        <div class="feedback-foot">
          <button class="fb-submit" :disabled="feedbackSubmitting" @click="submitFeedback">
            {{ feedbackSubmitting ? '提交中…' : '提交反馈' }}
          </button>
        </div>
      </div>
    </transition>

    <!-- 可拖动悬浮栏：默认收缩为头像，点击展开 / 收起 -->
    <div class="faq-rail" :class="{ open: railOpen }">
      <transition name="rail-expand">
        <div v-if="railOpen" class="rail-btns">
          <div class="rail-btn" title="智能问答" @click="togglePanel">
            <el-icon><Service /></el-icon>
          </div>
          <div class="rail-btn" title="意见反馈" @click="toggleFeedback">
            <el-icon><ChatDotRound /></el-icon>
          </div>
        </div>
      </transition>

      <div
        class="rail-avatar"
        :title="railOpen ? '收起' : '智能助手'"
        @mousedown.prevent="startDrag"
        @click="onAvatarClick"
      >
        <el-icon v-if="!railOpen"><Service /></el-icon>
        <el-icon v-else><Close /></el-icon>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, nextTick, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import { apiBase, authHeaders, onUnauthorized } from '../api/request'
import {
  Service,
  ChatDotRound,
  Close,
  Promotion
} from '@element-plus/icons-vue'

const panelOpen = ref(false)
const feedbackOpen = ref(false)
const railOpen = ref(false)
const draft = ref('')
const typing = ref(false)
const busy = ref(false)
const messages = ref([])
const msgBox = ref(null)
const rootEl = ref(null)

// 拖动状态：null 表示用默认 CSS 定位（右中），拖动后改为 left/top
const rootPos = ref(null)
const panelFlip = ref(false)

// 意见反馈表单
const feedbackType = ref('bug')
const feedbackContent = ref('')
const feedbackContact = ref('')
const feedbackSubmitting = ref(false)

// 会话标识：刷新页面保持不变，便于 FAQ Platform 串联多轮
const sessionId = ref(localStorage.getItem('liteerp_faq_session') || newSessionId())

// 悬浮窗固定是站内通道：围栏按通道判定，所以每次提问都要带上，不能靠服务端猜
const CHANNEL = 'WEB_WIDGET'

// 后端配置决定标题与欢迎语；连本地话术都没开时整个入口不展示。
// 初值必须是 false：通道关闭时不能在"还没读到状态"的那一瞬间先闪一个按钮出来
const available = ref(false)
const assistantTitle = ref('智能助手')
const greetingText = ref('你好，我是 LiteERP 智能助手，请问有什么可以帮你？')

const quick = [
  '如何创建采购订单？',
  '如何查看经营报表？',
  '如何新增物料？',
  '销售出库怎么操作？'
]

const rootStyle = computed(() => {
  if (!rootPos.value) return {}
  return {
    left: rootPos.value.x + 'px',
    top: rootPos.value.y + 'px',
    right: 'auto',
    bottom: 'auto',
    transform: 'none'
  }
})

onMounted(async () => {
  await loadStatus()
  messages.value.push({ id: 1, role: 'assistant', content: greetingText.value })
})

/** 读一次助手状态：没接入又没本地话术时隐藏入口，避免给用户一个点了就报错的按钮。 */
async function loadStatus() {
  try {
    const resp = await fetch(`${apiBase}/faq/status?channel=${CHANNEL}`, { headers: authHeaders() })
    if (!resp.ok) {
      // 状态读不到时不能把入口藏起来：可能是临时故障或登录态过期，让问答链路自己给提示
      available.value = true
      return
    }
    const body = await resp.json()
    const data = body?.data
    if (!data) {
      available.value = true
      return
    }
    // 通道围栏关掉时连入口都不露：用户看不到按钮，就不会去问"为什么点了没反应"
    available.value = data.enabled !== false && data.channelEnabled !== false
    if (data.title) assistantTitle.value = data.title
    if (data.greeting) greetingText.value = data.greeting
  } catch (e) {
    // 状态接口异常不影响使用：保持默认文案，让问答自己给出降级提示
    available.value = true
  }
}

onBeforeUnmount(() => {
  document.removeEventListener('mousemove', onDrag)
  document.removeEventListener('mouseup', stopDrag)
})

function newSessionId() {
  const id = 'erp-' + Math.random().toString(36).slice(2) + Date.now().toString(36)
  localStorage.setItem('liteerp_faq_session', id)
  return id
}

// ==================== 拖动 ====================

let dragging = false
let moved = false
let startX = 0
let startY = 0
let origX = 0
let origY = 0

function startDrag(e) {
  if (e.button !== 0) return
  const rect = rootEl.value.getBoundingClientRect()
  dragging = true
  moved = false
  startX = e.clientX
  startY = e.clientY
  origX = rect.left
  origY = rect.top
  document.addEventListener('mousemove', onDrag)
  document.addEventListener('mouseup', stopDrag)
}

function onDrag(e) {
  if (!dragging) return
  const dx = e.clientX - startX
  const dy = e.clientY - startY
  if (!moved && Math.abs(dx) + Math.abs(dy) < 5) return
  moved = true
  const x = Math.min(Math.max(4, origX + dx), window.innerWidth - 64)
  const y = Math.min(Math.max(4, origY + dy), window.innerHeight - 64)
  rootPos.value = { x, y }
  panelFlip.value = x < window.innerWidth / 2
}

function stopDrag() {
  dragging = false
  document.removeEventListener('mousemove', onDrag)
  document.removeEventListener('mouseup', stopDrag)
}

function onAvatarClick() {
  if (moved) {
    moved = false
    return
  }
  if (railOpen.value) {
    // 收起悬浮栏时把面板一起关掉：面板顶部可能被视口截断，只剩这里能点
    railOpen.value = false
    panelOpen.value = false
    feedbackOpen.value = false
    return
  }
  railOpen.value = true
}

// ==================== 面板与操作 ====================

function togglePanel() {
  panelOpen.value = !panelOpen.value
  if (panelOpen.value) {
    feedbackOpen.value = false
    nextTick(() => msgBox.value?.scrollTo({ top: msgBox.value.scrollHeight }))
  }
}

function toggleFeedback() {
  feedbackOpen.value = !feedbackOpen.value
  if (feedbackOpen.value) {
    panelOpen.value = false
  }
}

async function submitFeedback() {
  const content = feedbackContent.value.trim()
  if (!content) {
    ElMessage.warning('请填写反馈内容')
    return
  }
  if (feedbackSubmitting.value) return
  feedbackSubmitting.value = true
  try {
    const resp = await fetch(`${apiBase}/system/feedback`, {
      method: 'POST',
      headers: authHeaders({ 'Content-Type': 'application/json' }),
      body: JSON.stringify({
        type: feedbackType.value,
        content,
        contact: feedbackContact.value.trim()
      })
    })
    if (resp.status === 401) {
      onUnauthorized()
      return
    }
    if (!resp.ok) {
      const text = await resp.text()
      throw new Error(parseError(text) || `提交失败(${resp.status})`)
    }
    ElMessage.success('感谢你的反馈，我们会尽快处理')
    feedbackOpen.value = false
    feedbackType.value = 'bug'
    feedbackContent.value = ''
    feedbackContact.value = ''
  } catch (err) {
    ElMessage.error(err.message || '提交失败，请稍后重试')
  } finally {
    feedbackSubmitting.value = false
  }
}

async function send(text) {
  const question = (text ?? draft.value).trim()
  if (!question || busy.value) return
  busy.value = true
  draft.value = ''
  messages.value.push({ id: Date.now(), role: 'user', content: question })
  const answer = { id: Date.now() + 1, role: 'assistant', content: '', traceId: null }
  messages.value.push(answer)
  typing.value = true
  await scrollBottom()

  try {
    const resp = await fetch(`${apiBase}/faq/ask/stream`, {
      method: 'POST',
      headers: authHeaders({ 'Content-Type': 'application/json' }),
      body: JSON.stringify({ question, sessionId: sessionId.value, channel: CHANNEL })
    })

    if (resp.status === 401) {
      onUnauthorized()
      throw new Error('登录已过期，请重新登录')
    }
    if (!resp.ok) {
      const text = await resp.text()
      throw new Error(parseError(text) || `请求失败(${resp.status})`)
    }
    if (!resp.body) {
      throw new Error('当前浏览器不支持流式响应')
    }

    await consumeSse(resp, (evt) => {
      if (evt.event === 'delta') {
        const d = evt.data || {}
        answer.content += d.text || ''
        scrollBottom()
      } else if (evt.event === 'done') {
        const d = evt.data || {}
        answer.traceId = d.traceId || null
      } else if (evt.event === 'error') {
        const e = evt.data || {}
        throw new Error(friendlyError(e.message))
      }
    })

    if (!answer.content) {
      answer.content = '抱歉，暂时没有找到答案，可以换个问法试试。'
    }
  } catch (err) {
    answer.content = friendlyError(err.message)
  } finally {
    typing.value = false
    busy.value = false
    await scrollBottom()
  }
}

async function feedback(msg, useful) {
  try {
    await fetch(`${apiBase}/faq/feedback`, {
      method: 'POST',
      headers: authHeaders({ 'Content-Type': 'application/json' }),
      body: JSON.stringify({ traceId: msg.traceId, useful })
    })
    msg.rated = true
  } catch (err) {
    ElMessage.error('反馈提交失败，请重试')
  }
}

async function scrollBottom() {
  await nextTick()
  if (msgBox.value) {
    msgBox.value.scrollTop = msgBox.value.scrollHeight
  }
}

function parseError(text) {
  try {
    const obj = JSON.parse(text)
    return obj.msg || obj.message
  } catch (e) {
    return null
  }
}

/** 把底层连接异常翻译成用户能看懂的话，不暴露技术栈细节。 */
function friendlyError(message) {
  const text = message || ''
  if (/ConnectException|Connection refused|ECONNREFUSED|timeout|SocketException|UnknownHost/i.test(text)) {
    return '智能助手服务暂时不可用，请稍后再试'
  }
  return text || '网络异常，请稍后重试'
}

/**
 * 解析 SSE 流。事件格式与 FAQ Platform 一致：event: 与 data: 行，空行分隔事件。
 */
async function consumeSse(resp, onEvent) {
  const reader = resp.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let event = 'message'
  let data = ''

  const handleLine = (line) => {
    if (line.startsWith('event:')) {
      event = line.slice(6).trim()
    } else if (line.startsWith('data:')) {
      data += (data ? '\n' : '') + line.slice(5).trim()
    } else if (line === '' && data) {
      let parsed = data
      try { parsed = JSON.parse(data) } catch (e) { /* 非 JSON 按原文 */ }
      onEvent({ event, data: parsed })
      event = 'message'
      data = ''
    }
  }

  while (true) {
    const { done, value } = await reader.read()
    buffer += decoder.decode(value || new Uint8Array(), { stream: !done })
    let idx
    while ((idx = buffer.indexOf('\n')) >= 0) {
      const line = buffer.slice(0, idx)
      buffer = buffer.slice(idx + 1)
      handleLine(line)
    }
    if (done) {
      if (buffer) handleLine(buffer)
      break
    }
  }
}
</script>

<style scoped>
.faq-root {
  position: fixed;
  right: 18px;
  top: 50%;
  transform: translateY(-50%);
  z-index: 3000;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}

/* 面板通用 */
.faq-panel {
  position: absolute;
  right: 64px;
  bottom: 0;
  width: min(360px, calc(100vw - 100px));
  height: min(520px, calc(100vh - 120px));
  background: var(--lite-surface);
  border-radius: 14px;
  box-shadow: 0 12px 40px rgba(0, 0, 0, 0.18);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--lite-border);
}

/* 悬浮栏被拖到屏幕左半边时，面板翻到右侧 */
.faq-panel.flip {
  left: 64px;
  right: auto;
}

.faq-feedback-panel {
  height: auto;
  max-height: min(520px, calc(100vh - 120px));
}

.faq-panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 14px;
  background: var(--lite-primary);
  color: #fff;
}

.faq-panel-title {
  font-size: 15px;
  font-weight: 600;
}

.faq-close {
  cursor: pointer;
  font-size: 18px;
}

.faq-messages {
  flex: 1;
  overflow-y: auto;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  background: var(--lite-bg);
}

.msg {
  display: flex;
  flex-direction: column;
}

.msg.user {
  align-items: flex-end;
}

.msg.assistant {
  align-items: flex-start;
}

.bubble {
  max-width: 84%;
  padding: 9px 12px;
  border-radius: 12px;
  font-size: 14px;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-word;
}

.msg.user .bubble {
  background: var(--lite-primary);
  color: #fff;
  border-bottom-right-radius: 4px;
}

.msg.assistant .bubble {
  background: var(--lite-surface);
  color: var(--lite-text);
  border: 1px solid var(--lite-border);
  border-bottom-left-radius: 4px;
}

.bubble.typing::after {
  content: '…';
  animation: blink 1s infinite;
}

@keyframes blink {
  50% { opacity: 0.3; }
}

.fb {
  display: flex;
  gap: 10px;
  margin-top: 4px;
  font-size: 12px;
  color: var(--lite-text-secondary);
}

.fb span {
  cursor: pointer;
}

.fb span:hover {
  color: var(--lite-primary);
}

.faq-quick {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 10px 14px;
  border-top: 1px solid var(--lite-border);
  background: var(--lite-surface);
}

.faq-quick span {
  font-size: 12px;
  color: var(--lite-primary);
  background: var(--lite-primary-soft);
  padding: 5px 10px;
  border-radius: 14px;
  cursor: pointer;
}

.faq-input {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding: 10px;
  border-top: 1px solid var(--lite-border);
  background: var(--lite-surface);
}

.faq-input textarea {
  flex: 1;
  resize: none;
  border: 1px solid var(--lite-border-strong);
  border-radius: 10px;
  padding: 9px 11px;
  font-size: 14px;
  font-family: inherit;
  max-height: 96px;
  outline: none;
}

.faq-input textarea:focus {
  border-color: var(--lite-primary);
}

.faq-send {
  width: 34px;
  height: 34px;
  cursor: pointer;
  color: #fff;
  background: var(--lite-primary);
  border-radius: 10px;
  padding: 7px;
}

.faq-send.disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

/* 反馈表单 */
.feedback-body {
  flex: 1;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  overflow-y: auto;
}

.fb-label {
  font-size: 13px;
  color: var(--lite-text-secondary);
  font-weight: 500;
}

.fb-select,
.fb-input,
.fb-textarea {
  width: 100%;
  border: 1px solid var(--lite-border-strong);
  border-radius: 10px;
  padding: 9px 11px;
  font-size: 14px;
  font-family: inherit;
  outline: none;
  box-sizing: border-box;
}

.fb-textarea {
  resize: vertical;
  min-height: 96px;
}

.fb-select:focus,
.fb-input:focus,
.fb-textarea:focus {
  border-color: var(--lite-primary);
}

.feedback-foot {
  padding: 10px 14px;
  border-top: 1px solid var(--lite-border);
  background: var(--lite-surface);
}

.fb-submit {
  width: 100%;
  padding: 10px 0;
  border: none;
  border-radius: 10px;
  background: var(--lite-primary);
  color: #fff;
  font-size: 14px;
  cursor: pointer;
}

.fb-submit:hover {
  background: var(--lite-primary-hover);
}

.fb-submit:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

/* 竖向悬浮栏 */
.faq-rail {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  background: var(--lite-surface);
  border: 1px solid var(--lite-border);
  border-radius: 24px;
  padding: 6px;
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.12);
}

.rail-btns {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
}

.rail-btn {
  width: 40px;
  height: 40px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  cursor: pointer;
  color: var(--lite-text-secondary);
  font-size: 18px;
  text-decoration: none;
  transition: all 0.15s;
}

.rail-btn:hover {
  background: var(--lite-primary-soft);
  color: var(--lite-primary);
}

.rail-avatar {
  width: 44px;
  height: 44px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--lite-primary);
  color: #fff;
  font-size: 20px;
  cursor: grab;
  user-select: none;
}

.rail-avatar:active {
  cursor: grabbing;
}

/* 悬浮栏展开 / 收起动画 */
.rail-expand-enter-active,
.rail-expand-leave-active {
  transition: all 0.2s ease;
}

.rail-expand-enter-from,
.rail-expand-leave-to {
  opacity: 0;
  transform: translateY(8px);
}

.faq-pop-enter-active,
.faq-pop-leave-active {
  transition: opacity 0.15s, transform 0.15s;
}

.faq-pop-enter-from,
.faq-pop-leave-to {
  opacity: 0;
  transform: translateY(8px);
}
</style>
