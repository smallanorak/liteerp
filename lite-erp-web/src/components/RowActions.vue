<template>
  <div class="row-actions">
    <el-button v-if="primary" link :type="primary.type || 'primary'" @click="primary.onClick">
      {{ primary.label }}
    </el-button>
    <!-- 只剩一个次要动作时不再套「更多」，省一次点击 -->
    <el-button v-if="flat" link @click="flat.onClick()">{{ flat.label }}</el-button>
    <el-popover
      v-if="menu.length"
      trigger="click"
      placement="bottom-end"
      :width="120"
      :teleported="true"
      popper-class="row-actions-pop"
    >
      <template #reference>
        <el-button link type="info" class="row-actions__more">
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
import { computed } from 'vue'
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