/**
 * 把「保存并提交」的响应整理成一句人话。
 *
 * 前半句固定说"现在能做什么"（已提交审批 / 已确认，可直接入库），
 * 后半句只留后端给的原因。后端文案常以结论开头或结尾
 * （"已提交审批，等待 部门经理审批"、"...，已直接确认"），
 * 直接拼会变成"已提交审批 · 已提交审批，等待…"这种重复。
 *
 * @param {object} res 提交接口返回体（含 instanceId / message）
 * @param {string} confirmedText 直通确认时的文案，如「已确认，可直接入库」
 */
export function submitResultMessage(res, confirmedText) {
  const primary = res?.instanceId ? '已提交审批' : confirmedText
  const reason = String(res?.message || '')
    .replace(/^已提交审批[，,。；;\s]*/, '')
    .replace(/^已确认[，,。；;\s]*/, '')
    .replace(/[，,]?\s*已直接确认$/, '')
    .replace(/[，,。；;\s]+$/, '')
  if (!reason || reason.includes(primary)) return primary
  return `${primary} · ${reason}`
}