<template>
  <div class="page" role="region" :aria-label="title + '档案列表'" :aria-busy="loading ? 'true' : 'false'">
    <div class="page-toolbar">
      <el-input
        v-model="keyword"
        placeholder="输入编码或名称搜索"
        clearable
        style="width: 240px"
        @keyup.enter="reload"
        @clear="reload"
      >
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <el-button @click="reload">查询</el-button>
      <div class="spacer"></div>
      <el-button text @click="downloadTpl">
        <el-icon><Download /></el-icon>下载模板
      </el-button>
      <el-upload
        v-if="can('md:edit')"
        :show-file-list="false"
        :before-upload="doImport"
        accept=".xlsx"
        class="inline-upload"
      >
        <el-button :loading="importing">
          <el-icon><Upload /></el-icon>批量导入
        </el-button>
      </el-upload>
      <el-button v-if="can('md:edit')" type="primary" @click="openCreate">
        <el-icon><Plus /></el-icon>新增{{ title }}
      </el-button>
    </div>

    <div class="card">
      <el-table :data="rows" v-loading="loading" stripe border size="default">
        <el-table-column
          v-for="col in columns"
          :key="col.prop"
          :prop="col.prop"
          :label="col.label"
          :width="col.width"
          :min-width="col.minWidth || 120"
          :align="col.align || 'left'"
          :formatter="col.formatter"
          show-overflow-tooltip
        />
        <el-table-column label="操作" width="140" fixed="right" align="center">
          <template #default="{ row }">
            <template v-if="can('md:edit')">
              <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
              <el-popconfirm title="确认删除该记录？" @confirm="remove(row)">
                <template #reference>
                  <el-button link type="danger">删除</el-button>
                </template>
              </el-popconfirm>
            </template>
            <span v-else class="readonly-hint">只读</span>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        class="pager"
        layout="total, sizes, prev, pager, next"
        :total="total"
        :current-page="page"
        :page-size="size"
        :page-sizes="[10, 20, 50, 100]"
        @current-change="onPageChange"
        @size-change="onSizeChange"
      />
    </div>

    <el-dialog v-model="dialogVisible" :title="form.id ? `编辑${title}` : `新增${title}`" width="560px">
      <el-form :model="form" :rules="rules" ref="formRef" label-width="96px">
        <el-form-item v-for="field in fields" :key="field.prop" :label="field.label" :prop="field.prop">
          <el-select
            v-if="field.type === 'select'"
            v-model="form[field.prop]"
            style="width: 100%"
            clearable
            @change="(val) => onSelectChange(field, val)"
          >
            <el-option
              v-for="opt in field.options"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
          <el-input-number
            v-else-if="field.type === 'number'"
            v-model="form[field.prop]"
            :min="0"
            :precision="field.precision ?? 2"
            style="width: 100%"
          />
          <el-switch
            v-else-if="field.type === 'switch'"
            v-model="form[field.prop]"
            :active-value="1"
            :inactive-value="0"
          />
          <el-input
            v-else
            v-model="form[field.prop]"
            :type="field.type === 'textarea' ? 'textarea' : 'text'"
            :rows="field.type === 'textarea' ? 3 : 1"
            :placeholder="field.placeholder"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '../stores/user'

const userStore = useUserStore()
const can = (code) => userStore.can(code)

const props = defineProps({
  title: { type: String, required: true },
  api: { type: Object, required: true },
  columns: { type: Array, required: true },
  fields: { type: Array, required: true }
})

const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const keyword = ref('')
const loading = ref(false)

const dialogVisible = ref(false)
const saving = ref(false)
const formRef = ref()
const form = reactive({})

const rules = {}
for (const field of props.fields) {
  if (field.required) {
    rules[field.prop] = [{ required: true, message: `请输入${field.label}`, trigger: 'blur' }]
  }
}

function blankForm() {
  const obj = {}
  for (const field of props.fields) {
    obj[field.prop] = field.default ?? (field.type === 'number' ? 0 : field.type === 'switch' ? 1 : '')
  }
  return obj
}

function resetForm(source = {}) {
  Object.keys(form).forEach((k) => delete form[k])
  Object.assign(form, blankForm(), source)
}

async function load() {
  loading.value = true
  try {
    const data = await props.api.page({ page: page.value, size: size.value, keyword: keyword.value })
    rows.value = data.records
    total.value = data.total
  } finally {
    loading.value = false
  }
}

function reload() {
  page.value = 1
  load()
}

function onPageChange(p) {
  page.value = p
  load()
}

function onSizeChange(s) {
  size.value = s
  page.value = 1
  load()
}

function openCreate() {
  resetForm()
  dialogVisible.value = true
}

function openEdit(row) {
  resetForm({ ...row })
  dialogVisible.value = true
}

function onSelectChange(field, val) {
  if (!field.options) return
  const opt = field.options.find((o) => o.value === val)
  if (field.linkedProp) {
    // 清空下拉时同步清掉冗余名称，否则"取消了副单位"还会带着旧名称提交
    form[field.linkedProp] = opt ? opt.label : ''
  }
}

async function save() {
  await formRef.value.validate(async (valid) => {
    if (!valid) return
    saving.value = true
    try {
      await props.api.save({ ...form })
      ElMessage.success('保存成功')
      dialogVisible.value = false
      load()
    } finally {
      saving.value = false
    }
  })
}

async function remove(row) {
  await props.api.remove(row.id)
  ElMessage.success('已删除')
  load()
}

onMounted(load)
defineExpose({ reload })

// ---------- Excel 导入 ----------

const importing = ref(false)

function escapeHtml(text) {
  return String(text ?? '').replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  })[c])
}

async function downloadTpl() {
  const blob = await props.api.downloadTemplate()
  const url = URL.createObjectURL(new Blob([blob]))
  const link = document.createElement('a')
  link.href = url
  link.download = `${props.title}导入模板.xlsx`
  link.click()
  URL.revokeObjectURL(url)
}

async function doImport(file) {
  importing.value = true
  try {
    const res = await props.api.importExcel(file)
    if (res.committed) {
      ElMessage.success(`导入成功 ${res.success} 条`)
      reload()
    } else {
      const list = res.errors
        .map((e) => `<li>第 ${e.rowNo} 行：${escapeHtml(e.message)}</li>`)
        .join('')
      ElMessageBox.alert(
        `<div class="import-error">
           <p>共 ${res.failed} 行有问题，<b>本次未写入任何数据</b>。修正后重新上传即可。</p>
           <ul>${list}</ul>
         </div>`,
        '导入被拒绝',
        {
          dangerouslyUseHTMLString: true,
          confirmButtonText: '知道了',
          customStyle: { maxWidth: '560px' }
        }
      )
    }
  } finally {
    importing.value = false
  }
  // 返回 false 阻止 el-upload 触发内置上传
  return false
}
</script>

<style scoped>
.pager {
  margin-top: 14px;
  justify-content: flex-end;
  display: flex;
}
.inline-upload {
  display: inline-block;
  margin: 0 12px;
}
</style>

<style>
.import-error ul {
  margin: 8px 0 0;
  padding-left: 18px;
  max-height: 320px;
  overflow: auto;
  color: #d14343;
  line-height: 1.7;
}
</style>