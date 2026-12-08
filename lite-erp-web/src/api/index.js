import request from './request'

// ---------- 认证 ----------
export const authApi = {
  login: (data) => request.post('/auth/login', data),
  me: () => request.get('/auth/me'),
  changePassword: (data) => request.post('/auth/password', data)
}

// ---------- 角色与权限 ----------
export const roleApi = {
  list: () => request.get('/system/roles'),
  permissions: () => request.get('/system/roles/permissions'),
  rolePermissions: (id) => request.get(`/system/roles/${id}/permissions`),
  savePermissions: (id, permissionIds) => request.put(`/system/roles/${id}/permissions`, permissionIds)
}

// ---------- 通用主数据 ----------
function masterData(resource) {
  return {
    page: (params) => request.get(`/md/${resource}`, { params }),
    // 不传参时后端返回前 200 条；搜索场景传 keyword + limit，避免把整表拉进内存
    list: (params) => request.get(`/md/${resource}/list`, { params }),
    search: (keyword, limit = 50) => request.get(`/md/${resource}/list`, { params: { keyword, limit } }),
    detail: (id) => request.get(`/md/${resource}/${id}`),
    save: (data) => request.post(`/md/${resource}`, data),
    remove: (id) => request.delete(`/md/${resource}/${id}`),
    importExcel: (file) => uploadFile(`/md/${resource}/import`, file),
    downloadTemplate: () => request.get(`/md/${resource}/import-template`, { responseType: 'blob' })
  }
}

// 统一的 multipart 上传封装
function uploadFile(url, file) {
  const form = new FormData()
  form.append('file', file)
  return request.post(url, form, { headers: { 'Content-Type': 'multipart/form-data' } })
}

export const materialApi = masterData('materials')
export const customerApi = masterData('customers')
export const supplierApi = masterData('suppliers')
export const warehouseApi = masterData('warehouses')
export const unitApi = masterData('units')

// ---------- 采购 ----------
export const purchaseApi = {
  orders: (params) => request.get('/pur/orders', { params }),
  orderDetail: (id) => request.get(`/pur/orders/${id}`),
  saveOrder: (data) => request.post('/pur/orders', data),
  confirmOrder: (id, config) => request.post(`/pur/orders/${id}/confirm`, null, config),
  closeOrder: (id) => request.post(`/pur/orders/${id}/close`),
  cancelOrder: (id) => request.post(`/pur/orders/${id}/cancel`),
  deleteOrder: (id) => request.delete(`/pur/orders/${id}`),

  receipts: (params) => request.get('/pur/receipts', { params }),
  receiptDetail: (id) => request.get(`/pur/receipts/${id}`),
  saveReceipt: (data) => request.post('/pur/receipts', data),
  confirmReceipt: (id) => request.post(`/pur/receipts/${id}/confirm`),
  reverseReceipt: (id, reason) =>
    request.post(`/pur/receipts/${id}/reverse`, null, { params: { reason } }),
  cancelReceipt: (id) => request.post(`/pur/receipts/${id}/cancel`),
  deleteReceipt: (id) => request.delete(`/pur/receipts/${id}`)
}

// ---------- 销售 ----------
export const salesApi = {
  orders: (params) => request.get('/sal/orders', { params }),
  orderDetail: (id) => request.get(`/sal/orders/${id}`),
  saveOrder: (data) => request.post('/sal/orders', data),
  confirmOrder: (id, config) => request.post(`/sal/orders/${id}/confirm`, null, config),
  closeOrder: (id) => request.post(`/sal/orders/${id}/close`),
  cancelOrder: (id) => request.post(`/sal/orders/${id}/cancel`),
  deleteOrder: (id) => request.delete(`/sal/orders/${id}`),
  customerCredit: (customerId, orderId) =>
    request.get(`/sal/customers/${customerId}/credit`, { params: { orderId } }),
  lastDeal: (materialId, customerId) =>
    request.get(`/sal/materials/${materialId}/last-deal`, { params: { customerId } }),

  shipments: (params) => request.get('/sal/shipments', { params }),
  shipmentDetail: (id) => request.get(`/sal/shipments/${id}`),
  saveShipment: (data) => request.post('/sal/shipments', data),
  confirmShipment: (id) => request.post(`/sal/shipments/${id}/confirm`),
  reverseShipment: (id, reason) =>
    request.post(`/sal/shipments/${id}/reverse`, null, { params: { reason } }),
  cancelShipment: (id) => request.post(`/sal/shipments/${id}/cancel`),
  deleteShipment: (id) => request.delete(`/sal/shipments/${id}`)
}

// ---------- 库存 ----------
export const inventoryApi = {
  stocks: (params) => request.get('/inv/stocks', { params }),
  batches: (params) => request.get('/inv/batches', { params }),
  warning: () => request.get('/inv/stocks/warning'),
  txns: (params) => request.get('/inv/txns', { params }),
  summary: () => request.get('/inv/summary'),
  importInitStock: (file) => uploadFile('/inv/stocks/import', file),
  downloadInitTemplate: () => request.get('/inv/stocks/import-template', { responseType: 'blob' })
}

// ---------- 往来账 ----------
export const financeApi = {
  arap: (params) => request.get('/fin/arap', { params }),
  summary: (type) => request.get('/fin/arap/summary', { params: { type } }),
  aging: (type) => request.get('/fin/arap/aging', { params: { type } }),
  open: (partnerId, type) => request.get('/fin/arap/open', { params: { partnerId, type } }),
  settle: (data) => request.post('/fin/settlements', data),
  settlements: (params) => request.get('/fin/settlements', { params }),
  settlementItems: (id) => request.get(`/fin/settlements/${id}/items`),
  reverseSettlement: (id, reason) =>
    request.post(`/fin/settlements/${id}/reverse`, null, { params: { reason } }),
  openingImport: (type, file) => uploadFile(`/fin/arap/opening-import?type=${type}`, file),
  openingTemplate: (type) =>
    request.get('/fin/arap/opening-template', { params: { type }, responseType: 'blob' })
}

// ---------- 库存调整 ----------
export const adjustmentApi = {
  page: (params) => request.get('/inv/adjustments', { params }),
  detail: (id) => request.get(`/inv/adjustments/${id}`),
  create: (data) => request.post('/inv/adjustments', data),
  confirm: (id) => request.post(`/inv/adjustments/${id}/confirm`),
  cancel: (id) => request.post(`/inv/adjustments/${id}/cancel`),
  reverse: (id, reason) =>
    request.post(`/inv/adjustments/${id}/reverse`, null, { params: { reason } })
}

// ---------- 采购退货 ----------
export const purReturnApi = {
  page: (params) => request.get('/pur/returns', { params }),
  detail: (id) => request.get(`/pur/returns/${id}`),
  draft: (receiptId) => request.get(`/pur/returns/draft/${receiptId}`),
  save: (data) => request.post('/pur/returns', data),
  update: (id, data) => request.put(`/pur/returns/${id}`, data),
  confirm: (id) => request.post(`/pur/returns/${id}/confirm`),
  reverse: (id, reason) =>
    request.post(`/pur/returns/${id}/reverse`, null, { params: { reason } }),
  cancel: (id) => request.post(`/pur/returns/${id}/cancel`),
  remove: (id) => request.delete(`/pur/returns/${id}`)
}

// ---------- 销售退货 ----------
export const salReturnApi = {
  page: (params) => request.get('/sal/returns', { params }),
  detail: (id) => request.get(`/sal/returns/${id}`),
  draft: (shipmentId) => request.get(`/sal/returns/draft/${shipmentId}`),
  save: (data) => request.post('/sal/returns', data),
  update: (id, data) => request.put(`/sal/returns/${id}`, data),
  confirm: (id) => request.post(`/sal/returns/${id}/confirm`),
  reverse: (id, reason) =>
    request.post(`/sal/returns/${id}/reverse`, null, { params: { reason } }),
  cancel: (id) => request.post(`/sal/returns/${id}/cancel`),
  remove: (id) => request.delete(`/sal/returns/${id}`)
}

// ---------- 仓库调拨 ----------
export const transferApi = {
  page: (params) => request.get('/inv/transfers', { params }),
  detail: (id) => request.get(`/inv/transfers/${id}`),
  save: (data) => request.post('/inv/transfers', data),
  update: (id, data) => request.put(`/inv/transfers/${id}`, data),
  confirm: (id) => request.post(`/inv/transfers/${id}/confirm`),
  reverse: (id, reason) =>
    request.post(`/inv/transfers/${id}/reverse`, null, { params: { reason } }),
  cancel: (id) => request.post(`/inv/transfers/${id}/cancel`),
  remove: (id) => request.delete(`/inv/transfers/${id}`)
}

// ---------- 发票台账 ----------
export const invoiceApi = {
  page: (params) => request.get('/fin/invoices', { params }),
  detail: (id) => request.get(`/fin/invoices/${id}`),
  save: (data) => request.post('/fin/invoices', data),
  remove: (id) => request.delete(`/fin/invoices/${id}`),
  candidates: (id) => request.get(`/fin/invoices/${id}/candidates`),
  match: (data) => request.post('/fin/invoices/match', data),
  unmatch: (linkId) => request.post(`/fin/invoices/links/${linkId}/remove`),
  discrepancies: () => request.get('/fin/invoices/discrepancies')
}

// ---------- 经营报表 ----------
export const reportApi = {
  overview: (params) => request.get('/fin/reports/overview', { params }),
  grossProfit: (params) => request.get('/fin/reports/gross-profit', { params }),
  turnover: (params) => request.get('/fin/reports/turnover', { params }),
  priceTrend: (params) => request.get('/fin/reports/price-trend', { params }),
  inventoryAging: () => request.get('/fin/reports/inventory-aging'),
  monthlyTrend: (months) => request.get('/fin/reports/trend', { params: { months } }),
  statement: (params) => request.get('/fin/arap/statement', { params })
}

// ---------- 系统设置与租户 ----------
export const settingApi = {
  all: () => request.get('/system/settings'),
  save: (data) => request.put('/system/settings', data),
  plugins: () => request.get('/system/plugins'),
  digestPreview: () => request.get('/system/digest/preview'),
  digestTest: () => request.post('/system/digest/test')
}

// ---------- 智能助手接入 ----------
export const faqApi = {
  status: (channel) => request.get('/faq/status', { params: channel ? { channel } : {} }),
  config: () => request.get('/system/faq/config'),
  saveConfig: (data) => request.put('/system/faq/config', data),
  testConfig: () => request.post('/system/faq/config/test'),
  phrases: () => request.get('/system/faq/phrases'),
  savePhrase: (data) => request.post('/system/faq/phrases', data),
  removePhrase: (id) => request.delete(`/system/faq/phrases/${id}`)
}

// ---------- 智能客服：通道围栏与敏感词 ----------
export const csApi = {
  fences: () => request.get('/cs/admin/fences'),
  saveFence: (channel, data) => request.put(`/cs/admin/fences/${channel}`, data),
  words: (params) => request.get('/cs/admin/sensitive-words', { params }),
  saveWord: (data) => request.post('/cs/admin/sensitive-words', data),
  removeWord: (id) => request.delete(`/cs/admin/sensitive-words/${id}`),
  checkText: (data) => request.post('/cs/admin/sensitive-words/check', data),
  openapiKeys: () => request.get('/cs/admin/openapi-keys'),
  createOpenapiKey: (data) => request.post('/cs/admin/openapi-keys', data),
  rotateOpenapiKey: (id) => request.post(`/cs/admin/openapi-keys/${id}/rotate`),
  removeOpenapiKey: (id) => request.delete(`/cs/admin/openapi-keys/${id}`)
}

export const tenantApi = {
  page: (params) => request.get('/system/tenants', { params }),
  create: (data) => request.post('/system/tenants', data),
  status: (id, status) =>
    request.put(`/system/tenants/${id}/status`, null, { params: { status } }),
  renew: (id, expireAt) =>
    request.put(`/system/tenants/${id}/expire`, null, { params: { expireAt } })
}

// ---------- Excel 导出 ----------
/** 触发浏览器下载：先拿 blob，再从内存生成 a[download]，避免 window.open 带不上 token */
export async function downloadExcel(path, params, fileName) {
  const blob = await request.get(path, { params, responseType: 'blob' })
  const url = window.URL.createObjectURL(new Blob([blob]))
  const link = document.createElement('a')
  link.href = url
  link.download = fileName.endsWith('.xlsx') ? fileName : `${fileName}.xlsx`
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  window.URL.revokeObjectURL(url)
}

export const exportApi = {
  stocks: (params) => downloadExcel('/inv/stocks/export', params, '库存余额'),
  txns: (params) => downloadExcel('/inv/txns/export', params, '出入库流水'),
  batches: (params) => downloadExcel('/inv/batches/export', params, '批次余量'),
  arap: (params) => downloadExcel('/fin/arap/export', params, '应收应付台账'),
  overview: (params) => downloadExcel('/fin/reports/overview/export', params, '经营看板'),
  grossProfit: (params) => downloadExcel('/fin/reports/gross-profit/export', params, '毛利报表'),
  turnover: (params) => downloadExcel('/fin/reports/turnover/export', params, '库存周转'),
  priceTrend: (params) => downloadExcel('/fin/reports/price-trend/export', params, '采购价格趋势')
}

// ---------- 组织架构 ----------
export const orgApi = {
  deptTree: () => request.get('/system/depts/tree'),
  depts: () => request.get('/system/depts'),
  saveDept: (data) => request.post('/system/depts', data),
  removeDept: (id) => request.delete(`/system/depts/${id}`),
  employees: (params) => request.get('/system/employees', { params }),
  saveEmployee: (data) => request.post('/system/employees', data),
  removeEmployee: (id) => request.delete(`/system/employees/${id}`),
  // 个人资料：登录即可访问，不依赖 sys:employee，且只开放联系方式
  myProfile: () => request.get('/system/employees/me'),
  saveMyProfile: (data) => request.post('/system/employees/me', data),
  // 人员下拉：传 roleCode 先按角色筛人，用于审批节点"选角色 → 选人"
  userOptions: (params) => request.get('/system/users/options', { params }),
  roleOptions: () => request.get('/system/roles/options')
}

// ---------- 审批流 ----------
export const workflowApi = {
  definitions: () => request.get('/workflow/definitions'),
  bizTypes: (excludeDefId) =>
    request.get('/workflow/definitions/biz-types', { params: { excludeDefId } }),
  saveDefinition: (data) => request.post('/workflow/definitions', data),
  toggleDefinition: (id, enabled) =>
    request.post(`/workflow/definitions/${id}/toggle`, null, { params: { enabled } }),
  removeDefinition: (id) => request.delete(`/workflow/definitions/${id}`),

  pending: (params) => request.get('/workflow/tasks/pending', { params }),
  handled: (params) => request.get('/workflow/tasks/handled', { params }),
  pendingCount: () => request.get('/workflow/tasks/pending-count'),
  approve: (id, comment) => request.post(`/workflow/tasks/${id}/approve`, { comment }),
  // mode: PREV 退回上一节点（默认） / INITIATOR 打回整单
  reject: (id, comment, mode) => request.post(`/workflow/tasks/${id}/reject`, { comment, mode }),

  instances: (params) => request.get('/workflow/instances', { params }),
  instanceDetail: (id) => request.get(`/workflow/instances/${id}`),
  instanceByBiz: (params) => request.get('/workflow/instances/by-biz', { params }),
  withdraw: (id) => request.post(`/workflow/instances/${id}/withdraw`)
}

// ---------- 批次效期 ----------
export const batchApi = {
  list: (params) => request.get('/inv/batches', { params }),
  expiring: (days = 30) => request.get('/inv/batches/expiring', { params: { days } })
}

// ---------- 系统（用户 / 角色） ----------
export const systemApi = {
  users: (params) => request.get('/system/users', { params }),
  saveUser: (data) => request.post('/system/users', data),
  deleteUser: (id) => request.delete(`/system/users/${id}`),
  resetPassword: (id, password) =>
    request.post(`/system/users/${id}/reset-password`, null, { params: { password } }),
  roles: () => request.get('/system/roles'),
  allPermissions: () => request.get('/system/roles/permissions'),
  rolePermissions: (id) => request.get(`/system/roles/${id}/permissions`),
  saveRolePermissions: (id, permissionIds) =>
    request.put(`/system/roles/${id}/permissions`, permissionIds),
  // 备份是整库数据，响应体是二进制包，必须走 blob
  backup: () => request.get('/system/backup', { responseType: 'blob', timeout: 600000 }),
  backupLatest: () => request.get('/system/backup/latest'),
  // 首启向导的样例数据：3 客户 5 物料 2 单据，重复调用不会灌出第二套
  sampleStatus: () => request.get('/system/sample/status'),
  sampleImport: () => request.post('/system/sample/import')
}