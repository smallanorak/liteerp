<template>
  <div class="row-actions">
    <el-button v-if="primary" link :type="primary.type || 'primary'" @click="primary.onClick">
      {{ primary.label }}
    </el-button>
    <el-popover
      v-if="more.length"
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
          v-for="a in more"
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