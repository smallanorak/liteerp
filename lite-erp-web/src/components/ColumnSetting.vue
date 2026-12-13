<template>
  <el-popover v-model:visible="open" placement="bottom-end" :width="220" trigger="click">
    <template #reference>
      <el-button ref="btn" class="col-setting-btn">
        <el-icon><Operation /></el-icon>列设置
      </el-button>
    </template>
    <div class="col-setting">
      <div class="col-setting__list">
        <div v-for="c in prefs.columns" :key="c" class="col-setting__item">
          <el-checkbox
            :model-value="prefs.visible[c] !== false"
            @change="prefs.toggle(c)"
          >
            {{ c }}
          </el-checkbox>
        </div>
      </div>
      <div class="col-setting__foot">
        <span class="col-setting__hint">按页面记住选择</span>
        <el-button link type="primary" size="small" @click="prefs.reset()">恢复默认</el-button>
      </div>
    </div>
  </el-popover>
</template>

<script setup>
import { nextTick, onMounted, ref, watch } from 'vue'

defineProps({
  prefs: { type: Object, required: true }
})

const open = ref(false)
const btn = ref(null)

// 同 RowActions：el-popover 的 reference 会丢掉 aria-haspopup / aria-expanded，DOM 层补，且要等重渲染之后
function syncAria(v) {
  const el = btn.value?.$el
  if (!el) return
  el.setAttribute('aria-haspopup', 'true')
  el.setAttribute('aria-expanded', v ? 'true' : 'false')
}

async function syncAriaAfterRender(v) {
  await nextTick()
  syncAria(v)
}

watch(open, syncAriaAfterRender)
onMounted(() => syncAria(false))
</script>

<style scoped>
.col-setting__list {
  max-height: 320px;
  overflow: auto;
}
.col-setting__item {
  line-height: 26px;
}
.col-setting__item :deep(.el-checkbox) {
  height: 26px;
  margin-right: 0;
}
.col-setting__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-top: 1px solid var(--lite-border);
  margin-top: 6px;
  padding-top: 6px;
}
.col-setting__hint {
  font-size: 12px;
  color: var(--lite-text-muted);
}
</style>