import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { purchaseApi, salesApi, workflowApi } from '../api'
import { useUserStore } from './user'

/**
 * 移动端待办角标。只在 /m 布局挂载和业务页操作后刷新，
 * 不轮询，避免仓库现场弱网时一直打接口。
 */
export const useMobileStore = defineStore('mobile', () => {
  const receiptCount = ref(0)
  const shipmentCount = ref(0)
  const approvalCount = ref(0)

  const taskCount = computed(() => receiptCount.value + shipmentCount.value + approvalCount.value)

  async function refreshBadges() {
    const user = useUserStore()
    const jobs = []

    if (user.can('pur:receipt')) {
      jobs.push(
        purchaseApi.receipts({ page: 1, size: 1, status: 'DRAFT' })
          .then((data) => { receiptCount.value = Number(data?.total || 0) })
          .catch(() => { receiptCount.value = 0 })
      )
    } else {
      receiptCount.value = 0
    }

    if (user.can('sal:shipment')) {
      jobs.push(
        salesApi.shipments({ page: 1, size: 1, status: 'DRAFT' })
          .then((data) => { shipmentCount.value = Number(data?.total || 0) })
          .catch(() => { shipmentCount.value = 0 })
      )
    } else {
      shipmentCount.value = 0
    }

    if (user.can('menu:workflow')) {
      jobs.push(
        workflowApi.pendingCount()
          .then((count) => { approvalCount.value = Number(count || 0) })
          .catch(() => { approvalCount.value = 0 })
      )
    } else {
      approvalCount.value = 0
    }

    await Promise.allSettled(jobs)
  }

  return { receiptCount, shipmentCount, approvalCount, taskCount, refreshBadges }
})
