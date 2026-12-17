import { postSubmitOrder } from '@/request/apis/order.js'
import { subscribe } from './subscribe.js'

function pay(data) {
  return new Promise((resolve, reject) => {
    uni.requestPayment({
      timeStamp: data.timeStamp, nonceStr: data.nonceStr,
      package: data.packageValue, signType: data.signType, paySign: data.paySign,
      success: resolve, fail: reject
    })
  })
}

export function quotedPrice(floorPrice, additionalAmount) {
  return (Number(floorPrice) + Number(additionalAmount || 0)).toFixed(2)
}

export async function submitOrder(page) {
  if (page.btnSubmitLoading) return
  page.btnSubmitLoading = true
  try {
    const form = { ...page.submitForm, attachImages: [...page.ossList] }
    if (page.ossFileList) form.attachFiles = [...page.ossFileList]
    await subscribe(page.$store.state.config?.templates?.order)
    const { data } = await postSubmitOrder(form)
    try {
      await pay(data)
      page.showSuccess('支付成功')
    } catch (_) {
      page.showWarning('请在订单详情中核对支付结果')
    }
    uni.redirectTo({ url: '/pages/API/order/detail/detail?id=' + data.orderId })
  } catch (err) {
    page.showDanger(typeof err === 'string' ? err : '下单失败，请重试')
  } finally {
    page.btnSubmitLoading = false
  }
}
