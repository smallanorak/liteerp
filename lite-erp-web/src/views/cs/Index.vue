<template>
  <div class="page cs-page">
    <div class="cs-head">
      <div class="cs-head__text">
        <h2 class="cs-head__title">智能客服</h2>
        <p class="cs-head__desc">
          用户提问先过敏感词：命中就拦下，不再往下走；没命中交给 FAQ 平台回答，答案回来后再检查一次才显示。
          平台地址与凭据由运维在服务端配置，这里只管话术和词条。
        </p>
      </div>
      <div class="cs-flow" aria-hidden="true">
        <span class="cs-flow__step">① 敏感词拦截</span>
        <span class="cs-flow__arrow">→</span>
        <span class="cs-flow__step">② 本地话术 / FAQ 平台</span>
        <span class="cs-flow__arrow">→</span>
        <span class="cs-flow__step">③ 输出复检</span>
      </div>
    </div>

    <div class="card cs-card">
      <el-tabs v-model="tab">
        <!-- ==================== 常用对话 ==================== -->
        <el-tab-pane name="phrases">
          <template #label>
            <span class="tab-label">常用对话<span class="tab-count">{{ phrases.length }}</span></span>
          </template>
          <p class="muted cs-tip">
            问题里包含任一关键词就直接回本地话术，不发远程、不消耗平台额度；内置话术已在生效，这里维护租户自己的补充。
          </p>
          <div class="toolbar">
            <el-input
              v-model="phraseFilter"
              clearable
              placeholder="按标题或关键词筛选"
              style="width: 260px"
            >
              <template #prefix><el-icon><Search /></el-icon></template>
            </el-input>
            <span class="spacer" />
            <el-button type="primary" :disabled="!can('cs:setting')" @click="openPhrase(null)">
              新增话术
            </el-button>
          </div>
          <el-table :data="filteredPhrases" border size="small" empty-text="还没有自定义话术，内置话术已在生效">
            <el-table-column prop="title" label="标题" width="170" />
            <el-table-column prop="keywords" label="关键词" min-width="180" show-overflow-tooltip />
            <el-table-column prop="answer" label="回复内容" min-width="260" show-overflow-tooltip />
            <el-table-column label="分类" width="100">
              <template #default="{ row }">{{ row.category || '未分类' }}</template>
            </el-table-column>
            <el-table-column label="状态" width="88" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="120" align="center">
              <template #default="{ row }">
                <el-button link type="primary" :disabled="!can('cs:setting')" @click="openPhrase(row)">编辑</el-button>
                <el-button link type="danger" :disabled="!can('cs:setting')" @click="removePhrase(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- ==================== 敏感词 ==================== -->
        <el-tab-pane name="words">
          <template #label>
            <span class="tab-label">敏感词<span class="tab-count">{{ words.length }}</span></span>
          </template>
          <p class="muted cs-tip">
            <b>拦截</b>命中即拒答；<b>脱敏</b>把命中片段换成 ***；<b>仅记录</b>只留痕不拦人；
            <b>豁免</b>显式放行（连内置词一起跳过）。内置词库随程序发布，不能删改；这里维护补充词和豁免。
          </p>
          <div class="toolbar">
            <el-select v-model="wordFilter.category" clearable placeholder="全部类别" style="width: 150px">
              <el-option label="违规内容" value="SENSITIVE" />
              <el-option label="非业务话题" value="OFF_TOPIC" />
              <el-option label="广告导流" value="AD" />
              <el-option label="他人隐私" value="PRIVACY" />
            </el-select>
            <el-input v-model="wordFilter.keyword" clearable placeholder="按词条搜索" style="width: 220px" @keyup.enter="loadWords" />
            <el-button @click="loadWords">查询</el-button>
            <span class="spacer" />
            <el-button :disabled="!can('cs:setting')" @click="checkVisible = true">检测一段文本</el-button>
            <el-button type="primary" :disabled="!can('cs:setting')" @click="openWord(null)">新增词条</el-button>
          </div>
          <el-table :data="words" border size="small" empty-text="还没有自定义词条，内置词库已在生效">
            <el-table-column label="词条" min-width="160">
              <template #default="{ row }">
                <div class="word-cell">
                  <span>{{ row.displayWord }}</span>
                  <span class="word-cell__meta">{{ scopeText(row) }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="类别" width="120">
              <template #default="{ row }">
                <el-tag size="small" effect="plain">{{ categoryText(row.category) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="动作" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="actionType(row.action)">{{ actionText(row.action) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="reply" label="命中话术" min-width="220" show-overflow-tooltip>
              <template #default="{ row }">{{ row.reply || '按类别取默认话术' }}</template>
            </el-table-column>
            <el-table-column label="状态" width="88" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="120" align="center">
              <template #default="{ row }">
                <el-button link type="primary" :disabled="!can('cs:setting')" @click="openWord(row)">编辑</el-button>
                <el-button link type="danger" :disabled="!can('cs:setting')" @click="removeWord(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 话术弹窗 -->
    <el-dialog v-model="phraseVisible" :title="phraseForm.id ? '编辑话术' : '新增话术'" width="560px">
      <el-form label-width="96px">
        <el-form-item label="标题">
          <el-input v-model="phraseForm.title" placeholder="如：新增采购订单" />
        </el-form-item>
        <el-form-item label="关键词">
          <el-input v-model="phraseForm.keywords" placeholder="多个用逗号分隔，问题里包含任一个即命中" />
        </el-form-item>
        <el-form-item label="分类">
          <el-input v-model="phraseForm.category" placeholder="运营标签，如：采购、库存；只用于分组，不参与匹配" />
        </el-form-item>
        <el-form-item label="生效通道">
          <el-select v-model="phraseForm.channelScope" style="width: 100%">
            <el-option label="全通道（推荐）" value="" />
            <el-option label="站内悬浮窗" value="WEB_WIDGET" />
            <el-option label="移动端 H5" value="MOBILE_WEB" />
            <el-option label="对外 OpenAPI" value="OPENAPI" />
          </el-select>
        </el-form-item>
        <el-form-item label="回复内容">
          <el-input v-model="phraseForm.answer" type="textarea" :rows="4" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="phraseForm.sortNo" :min="0" :max="999" />
          <el-switch v-model="phraseForm.enabled" style="margin-left: 16px" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="phraseVisible = false">取消</el-button>
        <el-button type="primary" :loading="phraseSaving" @click="savePhrase">保存</el-button>
      </template>
    </el-dialog>

    <!-- 敏感词弹窗 -->
    <el-dialog v-model="wordVisible" :title="wordForm.id ? '编辑敏感词' : '新增敏感词'" width="600px">
      <el-form label-width="96px">
        <el-form-item label="词条">
          <el-input v-model="wordForm.word" placeholder="如：虚开发票；入库前会自动去掉空格和符号" />
        </el-form-item>
        <el-form-item label="类别">
          <el-select v-model="wordForm.category" style="width: 180px">
            <el-option label="违规内容" value="SENSITIVE" />
            <el-option label="非业务话题" value="OFF_TOPIC" />
            <el-option label="广告导流" value="AD" />
            <el-option label="他人隐私" value="PRIVACY" />
          </el-select>
        </el-form-item>
        <el-form-item label="动作">
          <el-radio-group v-model="wordForm.action">
            <el-radio-button value="BLOCK">拦截</el-radio-button>
            <el-radio-button value="MASK">脱敏</el-radio-button>
            <el-radio-button value="WARN">仅记录</el-radio-button>
            <el-radio-button value="ALLOW">豁免</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="作用范围">
          <el-radio-group v-model="wordForm.scope">
            <el-radio-button value="BOTH">输入+输出</el-radio-button>
            <el-radio-button value="INPUT">仅输入</el-radio-button>
            <el-radio-button value="OUTPUT">仅输出</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="适用通道">
          <el-select v-model="wordForm.channels" multiple collapse-tags placeholder="不选表示全部通道" style="width: 100%">
            <el-option label="站内悬浮窗" value="WEB_WIDGET" />
            <el-option label="移动端 H5" value="MOBILE_WEB" />
            <el-option label="对外 OpenAPI" value="OPENAPI" />
          </el-select>
        </el-form-item>
        <el-form-item label="命中话术">
          <el-input
            v-model="wordForm.reply"
            type="textarea"
            :rows="2"
            :placeholder="wordForm.action === 'MASK' ? '脱敏动作固定替换为 ***，这里不用填' : '留空按类别取默认话术'"
            :disabled="wordForm.action === 'MASK'"
          />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="wordForm.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="wordVisible = false">取消</el-button>
        <el-button type="primary" :loading="wordSaving" @click="saveWord">保存</el-button>
      </template>
    </el-dialog>

    <!-- 文本检测 -->
    <el-dialog v-model="checkVisible" title="检测一段文本" width="620px">
      <p class="muted" style="margin-top: 0">只看命中结果，不改任何配置。发版前用它确认新词不会误杀正常问题。</p>
      <el-input v-model="checkForm.text" type="textarea" :rows="3" placeholder="粘贴一句用户可能问的话" />
      <div style="margin-top: 12px">
        <el-select v-model="checkForm.channel" clearable placeholder="不限通道" style="width: 180px">
          <el-option label="站内悬浮窗" value="WEB_WIDGET" />
          <el-option label="移动端 H5" value="MOBILE_WEB" />
          <el-option label="对外 OpenAPI" value="OPENAPI" />
        </el-select>
        <el-button type="primary" :loading="checking" style="margin-left: 12px" @click="runCheck">检测</el-button>
      </div>
      <el-table :data="checkHits" border size="small" style="margin-top: 12px" empty-text="没有命中">
        <el-table-column prop="word" label="命中词" min-width="150" />
        <el-table-column prop="category" label="类别" width="130" />
        <el-table-column prop="action" label="动作" width="100" />
        <el-table-column prop="source" label="来源" width="110" />
      </el-table>
      <template #footer>
        <el-button @click="checkVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { faqApi, csApi } from '../../api'
import { useUserStore } from '../../stores/user'

const userStore = useUserStore()
const can = (code) => userStore.can(code)

const tab = ref('phrases')

// ---------- 常用对话 ----------
const phrases = ref([])
const phraseFilter = ref('')
const phraseVisible = ref(false)
const phraseSaving = ref(false)
const phraseForm = reactive({
  id: null, title: '', keywords: '', answer: '', category: '', channelScope: '', sortNo: 0, enabled: true
})

/** 本地筛选：话术量以几十条为量级，不额外开后端查询参数 */
const filteredPhrases = computed(() => {
  const q = phraseFilter.value.trim().toLowerCase()
  if (!q) {
    return phrases.value
  }
  return phrases.value.filter((row) =>
    `${row.title || ''} ${row.keywords || ''}`.toLowerCase().includes(q)
  )
})

// ---------- 敏感词 ----------
const words = ref([])
const wordFilter = reactive({ category: '', keyword: '' })
const wordVisible = ref(false)
const wordSaving = ref(false)
const wordForm = reactive({
  id: null, word: '', category: 'SENSITIVE', action: 'BLOCK', scope: 'BOTH',
  channels: [], reply: '', enabled: true
})
const checkVisible = ref(false)
const checking = ref(false)
const checkForm = reactive({ text: '', channel: '' })
const checkHits = ref([])

async function loadPhrases() {
  try {
    phrases.value = (await faqApi.phrases()) || []
  } catch (e) {
    phrases.value = []
  }
}

function openPhrase(row) {
  Object.assign(phraseForm, row
    ? {
        id: row.id, title: row.title, keywords: row.keywords, answer: row.answer,
        category: row.category || '', channelScope: row.channelScope || '', sortNo: row.sortNo, enabled: row.enabled
      }
    : { id: null, title: '', keywords: '', answer: '', category: '', channelScope: '', sortNo: 0, enabled: true })
  phraseVisible.value = true
}

async function savePhrase() {
  if (!phraseForm.title.trim() || !phraseForm.keywords.trim() || !phraseForm.answer.trim()) {
    ElMessage.warning('标题、关键词、回复内容都要填')
    return
  }
  phraseSaving.value = true
  try {
    await faqApi.savePhrase({ ...phraseForm })
    phraseVisible.value = false
    await loadPhrases()
    ElMessage.success('话术已保存')
  } finally {
    phraseSaving.value = false
  }
}

async function removePhrase(row) {
  await ElMessageBox.confirm(`删除话术「${row.title}」？`, '提示', { type: 'warning' })
  await faqApi.removePhrase(row.id)
  await loadPhrases()
  ElMessage.success('已删除')
}

async function loadWords() {
  try {
    words.value = (await csApi.words({
      category: wordFilter.category || undefined,
      keyword: wordFilter.keyword || undefined
    })) || []
  } catch (e) {
    words.value = []
  }
}

function openWord(row) {
  Object.assign(wordForm, row
    ? {
        id: row.id,
        word: row.displayWord || row.word,
        category: row.category,
        action: row.action,
        scope: row.scope,
        channels: row.channelScope ? row.channelScope.split(',').filter(Boolean) : [],
        reply: row.reply || '',
        enabled: row.enabled
      }
    : { id: null, word: '', category: 'SENSITIVE', action: 'BLOCK', scope: 'BOTH', channels: [], reply: '', enabled: true })
  wordVisible.value = true
}

async function saveWord() {
  if (!wordForm.word.trim()) {
    ElMessage.warning('词条不能为空')
    return
  }
  wordSaving.value = true
  try {
    await csApi.saveWord({
      id: wordForm.id,
      word: wordForm.word.trim(),
      category: wordForm.category,
      action: wordForm.action,
      scope: wordForm.scope,
      channelScope: wordForm.channels.join(','),
      reply: wordForm.reply,
      enabled: wordForm.enabled
    })
    wordVisible.value = false
    await loadWords()
    ElMessage.success('已保存，下一个提问生效')
  } finally {
    wordSaving.value = false
  }
}

async function removeWord(row) {
  await ElMessageBox.confirm(`删除词条「${row.displayWord}」？`, '提示', { type: 'warning' })
  await csApi.removeWord(row.id)
  await loadWords()
  ElMessage.success('已删除')
}

async function runCheck() {
  if (!checkForm.text.trim()) {
    ElMessage.warning('先填一段文本')
    return
  }
  checking.value = true
  try {
    checkHits.value = (await csApi.checkText({
      text: checkForm.text.trim(),
      channel: checkForm.channel || undefined
    })) || []
  } finally {
    checking.value = false
  }
}

function channelText(channel) {
  if (!channel) {
    return '全通道'
  }
  return { WEB_WIDGET: '站内悬浮窗', MOBILE_WEB: '移动端 H5', OPENAPI: '对外 OpenAPI' }[channel] || channel
}

/** 逗号分隔的通道转中文；空表示全部通道。 */
function channelsText(scope) {
  if (!scope) {
    return '全部'
  }
  return scope.split(',').filter(Boolean).map(channelText).join('、')
}

/** 表格第二行的小字：作用范围 + 通道，省掉两列横向占位。 */
function scopeText(row) {
  const scope = { BOTH: '输入+输出', INPUT: '仅输入', OUTPUT: '仅输出' }[row.scope] || row.scope
  return `${scope} · ${channelsText(row.channelScope)}`
}

function categoryText(category) {
  return {
    SENSITIVE: '违规内容',
    OFF_TOPIC: '非业务话题',
    AD: '广告导流',
    PRIVACY: '他人隐私'
  }[category] || category
}

function actionType(action) {
  return { BLOCK: 'danger', MASK: 'primary', WARN: 'warning', ALLOW: 'success' }[action] || 'info'
}

function actionText(action) {
  return { BLOCK: '拦截', MASK: '脱敏', WARN: '仅记录', ALLOW: '豁免' }[action] || action
}

onMounted(() => {
  loadPhrases()
  loadWords()
})
</script>

<style scoped>
.cs-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px 24px;
  margin-bottom: 14px;
}

.cs-head__title {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--lite-text);
}

.cs-head__desc {
  margin: 6px 0 0;
  max-width: 720px;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--lite-text-muted);
}

.cs-flow {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--lite-text-secondary);
}

.cs-flow__step {
  padding: 4px 10px;
  border-radius: 999px;
  background: var(--lite-surface-2);
  border: 1px solid var(--lite-border);
  white-space: nowrap;
}

.cs-flow__arrow {
  color: var(--lite-text-muted);
}

.cs-card {
  padding: 6px 16px 16px;
}

.cs-tip {
  margin: 0 0 12px;
  line-height: 1.7;
}

.toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.spacer {
  flex: 1;
}

.tab-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.tab-count {
  min-width: 20px;
  padding: 0 5px;
  font-size: 11px;
  line-height: 16px;
  text-align: center;
  border-radius: 8px;
  color: var(--lite-text-muted);
  background: var(--lite-surface-2);
  border: 1px solid var(--lite-border);
}

.word-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.word-cell__meta {
  font-size: 11px;
  color: var(--lite-text-muted);
}
</style>