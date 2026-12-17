// 未配置、旧客户端或用户拒绝订阅，都继续原操作。
export function subscribe(template) {
  if (!template || typeof wx === 'undefined' || !wx.requestSubscribeMessage) return Promise.resolve()
  return new Promise(resolve => {
    wx.requestSubscribeMessage({ tmplIds: [template], complete: resolve })
  })
}
