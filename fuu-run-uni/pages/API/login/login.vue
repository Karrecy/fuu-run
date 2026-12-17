<template>
  <view class="login">
    <view>{{ message }}</view>
    <button v-if="!busy" @click="retry">重新登录</button>
  </view>
</template>
<script>
import { login } from '@/request/apis/login.js'
export default {
  data: () => ({ busy: false, message: '' }),
  onLoad() { this.retry() },
  methods: {
    async retry() {
      this.busy = true
      this.message = '正在登录'
      try {
        await login.call(this)
        if (this.$store.state.currSchool) uni.switchTab({ url: '/pages/tabBar/index/index' })
      } catch (_) { this.message = '暂时无法登录，请重试' }
      finally { this.busy = false }
    }
  }
}
</script>
<style scoped>.login { padding: 100rpx 60rpx; text-align: center; } button { margin-top: 32rpx; }</style>
