import { tansParams } from '@/utils/utils.js'
import { apiBase, socketUrl } from '@/config/endpoints.js'

export const upload_url = apiBase + '/system/oss/upload'
export const ws_url = socketUrl

let recover
let recovery
export function onSessionExpired(handler) {
  recover = handler
}

// 登录过期只恢复会话，原请求明确结束，避免自动重发下单、支付等写操作。
function expired(path) {
  if (!recover || ['/xcxLogin', '/xcxCheckLogin', '/getInfo'].includes(path) || recovery) return
  uni.removeStorageSync('token')
  recovery = Promise.resolve().then(recover).catch(() => {
    uni.showToast({ title: '登录已失效，请重新登录', icon: 'none' })
  }).finally(() => { recovery = null })
}

function headers(extra) {
  const token = uni.getStorageSync('token')
  return { ...extra, ...(token ? { Authorization: 'Bearer ' + token } : {}) }
}

function unwrap(response, path) {
  const data = typeof response.data === 'string' ? JSON.parse(response.data || '{}') : response.data
  if (response.statusCode === 401 || data?.code === 401) {
    expired(path)
    throw new Error('登录已过期，请稍后重试')
  }
  if (data?.code === 200 && response.statusCode >= 200 && response.statusCode < 300) return data
  throw new Error(data?.msg || data?.message || '请求失败，请重试')
}

export function uploadFile(filePath, formData) {
  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: upload_url, filePath, name: 'file', formData, header: headers({}),
      success(res) {
        try { resolve(unwrap(res, '/system/oss/upload')) }
        catch (err) { reject(err.message || '上传失败，请重试') }
      },
      fail() { reject('网络异常，上传失败') },
      complete() { uni.hideLoading() }
    })
  })
}

export function request(params) {
  const method = params.method || 'get'
  const query = method.toLowerCase() === 'get' && params.params ? '?' + tansParams(params.params) : ''
  return new Promise((resolve, reject) => {
    if (params.showLoading) uni.showLoading({ title: '加载中...' })
    uni.request({
      url: apiBase + params.url + query, method, data: params.data || {},
      header: headers({ 'Content-Type': 'application/json', ...params.header }),
      success(res) {
        try { resolve(unwrap(res, params.url)) }
        catch (err) { reject(err.message || '响应格式错误') }
      },
      fail() { reject('网络连接失败，请重试') },
      complete() { if (params.showLoading) uni.hideLoading() }
    })
  })
}
