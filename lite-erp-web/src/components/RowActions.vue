<template>
  <div class="row-actions">
    <el-button v-if="primary" link :type="primary.type || 'primary'" @click="primary.onClick">
      {{ primary.label }}
    </el-button>
    <!-- 只剩一个次要动作时不再套「更多」，省一次点击 -->
    <el-button v-if="flat" link @click="flat.onClick()">{{ flat.label }}</el-button>
    <el-popover
      v-if="menu.length"
      v-model:visible="moreOpen"
      trigger="click"
      placement="bottom-end"
      :width="120"
      :teleported="true"
      popper-class="row-actions-pop"
    >
      <template #reference>
        <el-button
          ref="moreBtn"
          link
          type="info"
          class="row-actions__more"
          aria-label="更多操作"
        >
          更多<el-icon class="row-actions__caret"><ArrowDown /></el-icon>
        </el-button>
      </template>
      <div class="row-actions__list">
        <el-button
          v-for="a in menu"
          :key="a.key"
          link
          :class="{ 'is-danger': a.danger }"
          @click="a.onClick()"
        >
          {{ a.label }}
        </el-button>
      </div>
    </el-popover>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { ArrowDown } from '@element-plus/icons-vue'

/**
 * 行内操作只露一个主动作，其余收进「更多」。
 * primary: { label, type?, onClick }；more: [{ key, label, danger?, onClick }]
 * 用 popover 而不是 dropdown：表格固定列的裁剪上下文里 dropdown 菜单会被切掉。
 */
const props = defineProps({
  primary: { type: Object, default: null },
  more: { type: Array, default: () => [] }
})

const more = computed(() => props.more.filter(Boolean))
// 只在展开态才需要 aria-expanded，单行独立，无需提升
const moreOpen = ref(false)
const moreBtn = ref(null)

/**
 * el-popover 的 reference 会重挂触发元素的 attrs，aria-haspopup / aria-expanded
 * 传进去留不住（只有 aria-label 能落到 button 上），所以在 DOM 层直接写入。
 * 展开/收起会触发 reference 重渲染，必须等这一帧渲染完再写，否则会被新 vnode 抹掉。
 */
function syncAria(open) {
  const el = moreBtn.value?.$el
  if (!el) return
  el.setAttribute('aria-haspopup', 'true')
  el.setAttribute('aria-expanded', open ? 'true' : 'false')
}

async function syncAriaAfterRender(open) {
  await nextTick()
  syncAria(open)
}

watch(moreOpen, syncAriaAfterRender)
onMounted(() => syncAria(false))
// 单个次要动作直接平铺，两个及以上才收进「更多」
const flat = computed(() => (more.value.length === 1 ? more.value[0] : null))
const menu = computed(() => (more.value.length > 1 ? more.value : []))
</script>

<style scoped>
.row-actions {
  display: flex;
  align-items: center;
  gap: 2px;
}

.row-actions__more {
  color: var(--lite-text-muted);
}

.row-actions__caret {
  margin-left: 2px;
  font-size: 11px;
}

.row-actions__list {
  display: flex;
  flex-direction: column;
  align-items: stretch;
}

:deep(.is-danger) {
  color: var(--lite-danger);
}
</style>