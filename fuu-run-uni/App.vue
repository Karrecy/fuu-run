<!-- 注意这里的 lang="scss"，并且没有 scoped -->
<style lang="scss">
	@import "nutui-uniapp/styles/index.scss"; 
	
</style>
<script>
import { login } from '@/request/apis/login.js'
import { onSessionExpired } from '@/request/request.js'

export default {
  onLaunch() {
    onSessionExpired(() => this.login())
    this.login().catch(() => {
      uni.showModal({
        title: '登录未完成', content: '请检查网络与小程序配置后重试', confirmText: '重试',
        success: ({ confirm }) => {
          if (confirm) uni.reLaunch({ url: '/pages/API/login/login' })
        }
      })
    })
  },
  methods: { login }
}
</script>
