<template>
  <el-date-picker
    v-model="range"
    type="daterange"
    unlink-panels
    range-separator="至"
    start-placeholder="开始日期"
    end-placeholder="结束日期"
    value-format="YYYY-MM-DD"
    :shortcuts="shortcuts"
    :clearable="true"
    class="date-range"
    @change="emit('change')"
  />
</template>

<script setup>
import { computed } from 'vue'

/**
 * 单据列表的日期区间筛选。
 * 默认不限（空值），placeholder 用"开始日期/结束日期"提示当前没筛，
 * 不做"默认本月"——老单据会莫名消失，是列表筛选最常见的坑。
 */
const props = defineProps({
  modelValue: { type: Array, default: () => [] }
})
const emit = defineEmits(['update:modelValue', 'change'])

const range = computed({
  get: () => (Array.isArray(props.modelValue) && props.modelValue.length === 2 ? props.modelValue : null),
  set: (v) => emit('update:modelValue', v && v.length === 2 ? v : [])
})

function startOfDay(d) {
  const x = new Date(d)
  x.setHours(0, 0, 0, 0)
  return x
}

function addDays(d, n) {
  const x = startOfDay(d)
  x.setDate(x.getDate() + n)
  return x
}

function addMonths(d, n) {
  const x = startOfDay(d)
  x.setMonth(x.getMonth() + n)
  return x
}

const today = () => startOfDay(new Date())

const shortcuts = [
  { text: '今日', value: () => [today(), today()] },
  {
    text: '本周',
    value: () => {
      const t = today()
      // 周一为一周起点，与国内习惯一致
      const offset = (t.getDay() + 6) % 7
      return [addDays(t, -offset), t]
    }
  },
  {
    text: '本月',
    value: () => {
      const t = today()
      return [startOfDay(new Date(t.getFullYear(), t.getMonth(), 1)), t]
    }
  },
  {
    text: '上月',
    value: () => {
      const t = today()
      const first = new Date(t.getFullYear(), t.getMonth() - 1, 1)
      const last = new Date(t.getFullYear(), t.getMonth(), 0)
      return [startOfDay(first), startOfDay(last)]
    }
  },
  { text: '近三个月', value: () => [addMonths(today(), -3), today()] }
]
</script>

<style scoped>
.date-range {
  width: 240px;
}
</style>