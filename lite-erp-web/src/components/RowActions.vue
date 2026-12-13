<template>
  <div class="row-actions">
    <el-button v-if="primary" link :type="primary.type || 'primary'" @click="primary.onClick">
      {{ primary.label }}
    </el-button>
    <el-dropdown v-if="more.length" trigger="click" placement="bottom-end" @command="onCommand">
      <el-button link type="info" class="row-actions__more">
        更多<el-icon class="row-actions__caret"><ArrowDown /></el-icon>
      </el-button>
      <template #dropdown>
        <el-dropdown-menu>
          <el-dropdown-item
            v-for="a in more"
            :key="a.key"
            :command="a.key"
            :class="{ 'is-danger': a.danger }"
          >
            {{ a.label }}
          </el-dropdown-item>
        </el-dropdown-menu>
      </template>
    </el-dropdown>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { ArrowDown } from '@element-plus/icons-vue'

/**
 * 行内操作只露一个主动作，其余收进「更多」。
 * primary: { label, type?, onClick }；more: [{ key, label, danger?, onClick }]
 */
const props = defineProps({
  primary: { type: Object, default: null },
  more: { type: Array, default: () => [] }
})

const more = computed(() => props.more.filter(Boolean))

function onCommand(key) {
  const action = more.value.find((a) => a.key === key)
  action?.onClick?.()
}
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

:deep(.is-danger) {
  color: var(--lite-danger);
}
</style>