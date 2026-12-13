/**
 * 列表查询参数：把页面里的 dateRange 数组摊成 startDate / endDate。
 *
 * 列表页的 query 里放 `dateRange: ['2026-12-01', '2026-12-31']`，直接透传后端是不认的，
 * 后端要的是两个平铺字段。这个函数统一处理，顺便把 dateRange 摘掉，
 * 避免它作为未知参数被拼进 URL。
 *
 * @param {object} query 列表页的 query 对象
 * @returns {object} 可直接交给 api 的参数
 */
export function withDateRange(query) {
  const { dateRange, ...rest } = query
  if (Array.isArray(dateRange) && dateRange.length === 2 && dateRange[0] && dateRange[1]) {
    rest.startDate = dateRange[0]
    rest.endDate = dateRange[1]
  }
  return rest
}