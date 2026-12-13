<template>
  <div class="page">
    <div class="card">
      <h3 class="section-title">公司信息（用于单据打印抬头）</h3>
      <el-form label-width="120px" style="max-width: 620px">
        <el-form-item label="公司名称">
          <el-input v-model="form['company.name']" placeholder="打印在单据顶部" />
        </el-form-item>
        <el-form-item label="公司地址">
          <el-input v-model="form['company.address']" />
        </el-form-item>
        <el-form-item label="联系电话">
          <el-input v-model="form['company.phone']" />
        </el-form-item>
        <el-form-item label="打印页脚">
          <el-input v-model="form['print.footer']" placeholder="如：本单据由 LiteERP 生成" />
        </el-form-item>
        <el-form-item label="效期预警天数">
          <el-input-number v-model="form['inventory.expiryWarnDays']" :min="1" :max="365" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :disabled="!can('sys:setting')" :loading="saving" @click="save">
            保存设置
          </el-button>
          <span class="muted" style="margin-left: 12px">改公司名不需要重新发版</span>
        </el-form-item>
      </el-form>
    </div>

    <div class="card" style="margin-top: 16px">
      <h3 class="section-title">数据备份</h3>
      <p class="muted" style="margin-top: 0">
        下载的是一个 zip：里面是 manifest.json（结构版本 + 关键表行数）和库文件。
        恢复请用命令行 <code>python scripts/restore.py</code>——它会在覆盖前检查端口是否被占用。
      </p>
      <el-button :disabled="!isAdmin" :loading="backingUp" @click="downloadBackup">
        下载备份包
      </el-button>
      <span class="muted" style="margin-left: 12px">只有管理员能下载：包里等同整库数据</span>
      <div v-if="isAdmin" class="backup-latest">{{ latestBackupText }}</div>
    </div>

    <div class="card" style="margin-top: 16px">
      <h3 class="section-title">经营日报推送</h3>
      <p class="muted" style="margin-top: 0">
        每天 09:00 把前一天的销售额、毛利、应收与库存余额推到群里。
        企业微信、钉钉、飞书的群机器人都可以直接填 webhook 地址；渠道留「自动识别」即可。
      </p>
      <el-form label-width="120px" style="max-width: 720px">
        <el-form-item label="开启推送">
          <el-switch v-model="form['digest.enabled']" active-value="true" inactive-value="false" />
          <span class="muted" style="margin-left: 12px">关闭时不发，配置保留</span>
        </el-form-item>
        <el-form-item label="推送渠道">
          <el-select v-model="form['digest.channel']" style="width: 180px">
            <el-option label="自动识别" value="auto" />
            <el-option label="企业微信" value="wecom" />
            <el-option label="钉钉" value="dingtalk" />
            <el-option label="飞书" value="feishu" />
            <el-option label="通用 JSON" value="generic" />
          </el-select>
        </el-form-item>
        <el-form-item label="Webhook 地址">
          <el-input
            v-model="form['digest.webhook']"
            placeholder="https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=..."
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :disabled="!can('sys:setting')" :loading="saving" @click="save">
            保存设置
          </el-button>
          <el-button :disabled="!can('sys:setting')" :loading="previewing" @click="previewDigest">
            预览
          </el-button>
          <el-button :disabled="!can('sys:setting')" :loading="testing" @click="sendDigestTest">
            发送测试
          </el-button>
        </el-form-item>
      </el-form>
    </div>

    <div class="card" style="margin-top: 16px">
      <h3 class="section-title">已加载插件</h3>
      <el-table :data="plugins" border size="small" empty-text="未加载任何插件（核心功能不依赖插件）">
        <el-table-column prop="name" label="插件" min-width="220" />
        <el-table-column prop="order" label="执行顺序" width="110" align="center" />
        <el-table-column label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.enabled ? 'success' : 'info'">
              {{ row.enabled ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
      <p class="muted" style="margin-top: 10px">
        扩展方式：实现 <code>ErpPlugin</code> 并声明为 Spring Bean，就能在单据确认/红冲后收到事件，
        不需要改主流程代码。
      </p>
    </div>

    <div class="card" style="margin-top: 16px">
      <h3 class="section-title">智能客服</h3>
      <p class="muted" style="margin-top: 0">
        常用对话与敏感词收进了「智能客服」页，入口在系统设置菜单里，
        也可以直接 <a href="#/system/cs">打开智能客服</a>。FAQ 平台地址与凭据由运维在服务端配置。
      </p>
    </div>

    <el-dialog v-model="digestVisible" title="经营日报预览" width="640px">
      <pre class="digest-preview">{{ digestText }}</pre>
      <template #footer>
        <el-button @click="digestVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { settingApi, systemApi } from '../../api'
import { useUserStore } from '../../stores/user'

const userStore = useUserStore()
const can = (code) => userStore.can(code)
const isAdmin = computed(() => userStore.user?.admin === true)

const form = reactive({})
const plugins = ref([])
const saving = ref(false)
const backingUp = ref(false)
const previewing = ref(false)
const testing = ref(false)
const digestVisible = ref(false)
const digestText = ref('')
const latestBackup = ref(null)

const latestBackupText = computed(() => {
  const info = latestBackup.value
  if (!info || !info.found) {
    return '服务器上还没有备份包。用 scripts/backup.py 放到 backups/ 目录后，这里会显示时间。'
  }
  const mb = (info.sizeBytes / 1024 / 1024).toFixed(1)
  return `最近一次：${info.modifiedAt?.replace('T', ' ').slice(0, 16)} · ${mb} MB · ${info.fileName}`
})

async function save() {
  saving.value = true
  try {
    const payload = {}
    Object.keys(form).forEach((key) => {
      payload[key] = form[key] === null || form[key] === undefined ? '' : String(form[key])
    })
    await settingApi.save(payload)
    ElMessage.success('设置已保存')
  } finally {
    saving.value = false
  }
}

onMounted(load)

async function load() {
  const data = await settingApi.all()
  Object.assign(form, data)
  try {
    plugins.value = await settingApi.plugins()
  } catch (e) {
    ElMessage.error('插件列表加载失败：' + (e?.message || e))
  }
  try {
    latestBackup.value = await systemApi.backupLatest()
  } catch {
    latestBackup.value = null
  }
}

async function previewDigest() {
  previewing.value = true
  try {
    const data = await settingApi.digestPreview()
    digestText.value = data.content
    digestVisible.value = true
  } finally {
    previewing.value = false
  }
}

async function sendDigestTest() {
  testing.value = true
  try {
    const data = await settingApi.digestTest()
    const channel = { wecom: '企业微信', dingtalk: '钉钉', feishu: '飞书', generic: '通用 JSON' }[data.channel] || data.channel
    ElMessage.success(`已发送到${channel}，去群里看一眼`)
  } finally {
    testing.value = false
  }
}

async function downloadBackup() {
  backingUp.value = true
  try {
    const res = await systemApi.backup()
    // 后端出错时返回的是 JSON，不能盲目当 zip 存下来
    const type = res.headers?.['content-type'] || ''
    if (type.includes('application/json')) {
      const text = await new Response(res.data).text()
      const msg = JSON.parse(text).msg || '备份失败'
      ElMessage.error(msg)
      return
    }
    const url = URL.createObjectURL(res.data)
    const a = document.createElement('a')
    const stamp = new Date().toISOString().slice(0, 19).replace(/[-:T]/g, '')
    a.href = url
    a.download = `liteerp-backup-${stamp}.zip`
    a.click()
    URL.revokeObjectURL(url)
    ElMessage.success('备份已下载，建议再拷一份到别的机器')
  } catch (e) {
    ElMessage.error('备份失败：' + (e?.message || e))
  } finally {
    backingUp.value = false
  }
}
</script>

<style scoped>
.section-title {
  margin: 0 0 16px;
  font-size: 15px;
  font-weight: 600;
}

.digest-preview {
  margin: 0;
  padding: 12px 14px;
  background: #f7f8fa;
  border-radius: 6px;
  font-size: 13px;
  line-height: 1.8;
  white-space: pre-wrap;
  word-break: break-word;
}

.backup-latest {
  margin-top: 12px;
  font-size: 13px;
  color: var(--lite-text-muted);
}
</style>
