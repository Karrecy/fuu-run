// 引入 request 文件
import { request } from '@/request/request.js'
import {getSchool} from "@/request/apis/school.js";

// 通知直达详情时，首页可能还没有完成登录。
export function whenReady(store, callback) {
  if (store.state.appLaunch) {
    callback()
    return
  }
  const stop = store.watch(state => state.appLaunch, ready => {
    if (!ready) return
    stop()
    callback()
  })
  return stop
}

let task
export function login() {
  if (!task) task = signIn(this.$store).finally(() => { task = null })
  return task
}

async function signIn(store) {
  const existing = uni.getStorageSync('token')
  const active = existing && (await checkLogin().catch(() => null))?.data
  if (!active) {
    const code = await getLoginCode()
    const response = await xcxLogin({ xcxCode: code })
    uni.setStorageSync('token', response.data.token)
  }
  const { data } = await getInfo()
  store.commit('login', data.user)
  store.commit('setConfig', { ...data.config, templates: data.templates })
  const school = uni.getStorageSync('currentSchool')
  if (school?.id) {
    const res = await getSchool(school.id)
    store.commit('setSchool', res.data)
    uni.setStorageSync('currentSchool', res.data)
  }
  store.commit('setAppLaunch', true)
  if (!school?.id) uni.navigateTo({ url: '/pages/API/school/select/select' })
}

const getLoginCode = () => {
  return new Promise((resolve, reject) => {
    uni.login({
      success: (res) => {
        if (res.code) {
          resolve(res.code); // 返回 code
        } else {
          reject('获取 code 失败');
        }
      },
      fail: (err) => {
        reject('登录失败: ' + err.errMsg); // 错误处理
      },
    });
  });
};

// 检查是否需要登录
export const checkLogin = () => {
  return request({
    url: '/xcxCheckLogin',
    method: 'get',
  });
};

// 登录
export const xcxLogin = (params) => {
  return request({
    url: '/xcxLogin',
    method: 'post',
    data: params,
    header: { 'Content-Type': 'application/x-www-form-urlencoded' },
  });
};

// 查询学习列表
export const getInfo = () => {
  return request({
    url: '/getInfo',
    method: 'get',
  });
};

// 获取用户协议
export const getAgreement = () => {
  return request({
    url: '/agreement',
    method: 'get',
  });
};

// 获取轮播图
export const getCarousel = () => {
  return request({
    url: '/carousel',
    method: 'get',
  });
};
