export const orderStatus = {
  0: '待支付', 1: '待接单', 2: '待配送', 3: '配送中',
  4: '已送达', 5: '已取消', 10: '已完成', 11: '已申诉'
}

export function deadlineOf(data, config) {
  const { orderMain: order, orderPayment: payment, progress } = data
  const timestamp = value => new Date(String(value).replace('T', ' ').replace(/-/g, '/')).getTime()
  if (order.deadlineAt) return timestamp(order.deadlineAt)
  // 旧单没有持久化截止时间，按当前阶段的真实起点推算。
  if (order.status === 0) return timestamp(order.createTime) + config.payCancelTtl * 60000
  if (order.status === 1) return timestamp(payment.paymentTime) + order.autoCancelTtl * 1000
  if (order.status === 4) return timestamp(progress.deliveredTime) + config.autoCompleteTtl * 3600000
  return 0
}

export function resetOrders(page) {
  page.listRevision++
  page.queryParams.pageNum = 1
  page.rows = []
  page.total = 0
  page.hasMore = true
  page.listLoading = false
}

export async function loadOrders(page, fetch, formatTime) {
  if (page.listLoading || !page.hasMore) return
  const revision = page.listRevision
  page.listLoading = true
  try {
    const res = await fetch({ ...page.queryParams })
    if (revision !== page.listRevision) return
    const rows = res.rows || []
    for (const row of rows) row.timeAgo = formatTime(row.createTime)
    page.total = Number(res.total)
    page.rows.push(...rows)
    page.queryParams.pageNum++
    page.hasMore = rows.length > 0 && page.rows.length < page.total
  } catch (err) {
    if (revision === page.listRevision) {
      uni.showToast({ title: typeof err === 'string' ? err : '加载失败，请重试', icon: 'none' })
    }
  } finally {
    if (revision === page.listRevision) {
      page.skeletonLoading = false
      page.listLoading = false
      uni.stopPullDownRefresh()
    }
  }
}
