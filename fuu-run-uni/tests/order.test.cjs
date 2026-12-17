const test = require('node:test')
const assert = require('node:assert/strict')
const { registerHooks } = require('node:module')
const { pathToFileURL } = require('node:url')

// HBuilderX 中 @ 指向小程序根目录。测试使用真实请求封装，只替换微信、uni 平台调用。
const root = new URL('../', pathToFileURL(__filename))
registerHooks({
  resolve(specifier, context, next) {
    const url = specifier.startsWith('@/') ? new URL(specifier.slice(2), root).href : specifier
    const resolved = next(url, context)
    if (resolved.url.startsWith(root.href) && !resolved.url.includes('/node_modules/')) {
      return { ...resolved, format: 'module' }
    }
    return resolved
  }
})

const { deadlineOf, orderStatus, resetOrders, loadOrders } = require('../utils/orders.js')
const { submitOrder, quotedPrice } = require('../utils/submitOrder.js')
const { request, uploadFile, onSessionExpired } = require('../request/request.js')
const { openOrderChat } = require('../request/websocket.js')
const { whenReady } = require('../request/apis/login.js')
const { subscribe } = require('../utils/subscribe.js')
test.beforeEach(() => {
  global.uni = { getStorageSync: () => '', stopPullDownRefresh() {}, hideLoading() {} }
})

test('同一订单不同阶段的起算点和状态文案', () => {
  const config = { payCancelTtl: 5, autoCompleteTtl: 24 }
  const order = { status: 0, createTime: '2026-04-01 08:00:00', autoCancelTtl: 1800 }
  const data = { orderMain: order, orderPayment: { paymentTime: '2026-04-01 08:03:00' },
    progress: { deliveredTime: '2026-04-01 09:00:00' } }
  const start = new Date(2026, 3, 1, 8).getTime()
  assert.equal(deadlineOf(data, config), start + 5 * 60000)
  order.status = 1
  assert.equal(deadlineOf(data, config), start + 33 * 60000)
  order.status = 4
  assert.equal(deadlineOf(data, config), start + 25 * 3600000)
  order.deadlineAt = '2026-04-02 10:00:00'
  assert.equal(deadlineOf(data, config), start + 26 * 3600000)
  assert.deepEqual([3, 4, 5].map(n => orderStatus[n]), ['配送中', '已送达', '已取消'])
})

test('切换筛选后忽略旧请求，连续触底同一页只请求一次', async () => {
  const page = { listRevision: 0, queryParams: {} }
  resetOrders(page)
  let finishOld
  const old = loadOrders(page, () => new Promise(r => { finishOld = r }), String)
  resetOrders(page)
  const fetched = []
  const fetch = async ({ pageNum }) => {
    fetched.push(pageNum)
    return { rows: [{ id: pageNum }], total: 2 }
  }
  await Promise.all([loadOrders(page, fetch, String), loadOrders(page, fetch, String)])
  finishOld({ rows: [{ id: 999 }], total: 9 })
  await old
  await loadOrders(page, fetch, String)
  await loadOrders(page, fetch, String)
  assert.deepEqual(fetched, [1, 2])
  assert.deepEqual(page.rows.map(r => r.id), [1, 2])
  assert.equal(page.hasMore, false)
})

test('并发失效只恢复一次会话，两个原请求均结束且不重放下单', async () => {
  let sent = 0
  let logged = 0
  uni.removeStorageSync = () => {}
  onSessionExpired(() => { logged++ })
  uni.request = ({ success }) => { sent++; success({ statusCode: 401, data: {} }) }
  const order = () => request({ url: '/order/order/add', method: 'post' })
  const results = await Promise.allSettled([order(), order()])
  assert.ok(results.every(x => x.status === 'rejected' && x.reason.includes('过期')))
  assert.equal(sent, 2)
  assert.equal(logged, 1)
})

test('上传非 JSON 响应和业务失败都能结束', async () => {
  uni.uploadFile = ({ success }) => success({ statusCode: 502, data: '<html>' })
  await assert.rejects(uploadFile('x', {}))
  uni.request = ({ success }) => success({ statusCode: 200, data: { code: 500, msg: '订单已取消' } })
  await assert.rejects(request({ url: '/order' }), err => err === '订单已取消')
})

test('拒绝订阅仍能下单，连点只提交一次，支付取消回到本单详情', async () => {
  assert.equal(quotedPrice('2.10', '0.20'), '2.30')
  global.wx = { requestSubscribeMessage: ({ complete }) => complete({ result: 'reject' }) }
  const sent = []
  uni.request = ({ data, success }) => {
    sent.push(data)
    success({ statusCode: 200, data: { code: 200, data: { orderId: '112233445566778899' } } })
  }
  let url, warning
  uni.requestPayment = ({ fail }) => fail()
  uni.redirectTo = options => { url = options.url }
  const form = { $store: { state: { config: { templates: { order: 'test-order' } } } }, submitForm: {}, ossList: [3], ossFileList: [7],
    showWarning: msg => { warning = msg }, showDanger: assert.fail }
  await Promise.all([submitOrder(form), submitOrder(form)])
  assert.deepEqual(sent, [{ attachImages: [3], attachFiles: [7] }])
  assert.match(url, /detail\?id=112233445566778899$/)
  assert.match(warning, /核对支付结果/)
  assert.equal(form.btnSubmitLoading, false)
})

test('退出聊天后旧连接不再收发，返回后使用新连接', async () => {
  const tasks = [], messages = []
  uni.connectSocket = () => {
    const t = { onOpen(f) { t.open = f }, onMessage(f) { t.receive = f },
      onClose(f) { t.close = f }, onError() {}, send({ success }) { success() } }
    tasks.push(t)
    return t
  }
  const enter = () => openOrderChat(m => messages.push(m), () => {})
  const first = enter()
  tasks[0].open()
  first.close()
  const next = enter()
  tasks[1].open()
  tasks[0].receive({ data: '{"id":1}' })
  tasks[1].receive({ data: '{"id":2}' })
  await assert.rejects(first.send('old'))
  await next.send('new')
  next.close()
  assert.deepEqual(messages, [{ id: 2 }])
})

test('通知直达详情会等待登录，提前退出后停止等待', () => {
  let listener, count = 0
  const store = {
    state: { appLaunch: false },
    watch(getter, cb) {
      listener = () => cb(getter(store.state))
      return () => { listener = undefined }
    }
  }
  const load = () => { count++ }
  const stop = whenReady(store, load)
  stop()
  assert.equal(listener, undefined)
  whenReady(store, load)
  assert.equal(count, 0)
  store.state.appLaunch = true
  listener()
  assert.equal(count, 1)
  assert.equal(listener, undefined)
  whenReady(store, load)
  assert.equal(count, 2)
})

test('未配置订阅模板时不弹授权', async () => {
  global.wx = { requestSubscribeMessage: assert.fail }
  await subscribe('')
})
