import { ws_url } from './request.js'

// 每个聊天页持有自己的连接，隐藏时连同重连计时器一起释放。
export function openOrderChat(onMessage, onOpen) {
  let current, timer
  let stopped = false
  let connected = false
  let attempts = 0

  function connect() {
    const task = uni.connectSocket({
      url: ws_url,
      header: { Authorization: 'Bearer ' + uni.getStorageSync('token') },
      complete() {}
    })
    current = task
    task.onOpen(() => {
      if (current !== task || stopped) return
      connected = true
      attempts = 0
      onOpen()
    })
    task.onMessage(({ data }) => {
      if (current !== task || stopped) return
      let message
      try { message = JSON.parse(data) } catch (_) { return }
      if (message) onMessage(message)
    })
    function lost() {
      if (current !== task || stopped) return
      current = null
      connected = false
      if (attempts++ < 10) timer = setTimeout(connect, 3000)
    }
    task.onClose(lost)
    task.onError(() => {
      lost()
      task.close()
    })
  }

  connect()
  return {
    send(data) {
      return new Promise((resolve, reject) => {
        if (!connected || !current) return reject(new Error('连接恢复中，请稍后重试'))
        current.send({ data, success: resolve, fail: () => reject(new Error('消息发送失败，请重试')) })
      })
    },
    close() {
      stopped = true
      connected = false
      clearTimeout(timer)
      current?.close()
      current = null
    }
  }
}
