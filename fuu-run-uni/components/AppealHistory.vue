<template>
  <view>
    <view v-if="!records.length" class="empty">暂无申诉记录</view>
    <view v-if="legacy.length" class="case">
      <text>历史材料（未区分申诉批次）</text>
      <view class="images">
        <image v-for="(src, i) in legacy" :key="i" :src="src" mode="aspectFill" @click="preview(legacy,i)" />
      </view>
    </view>
    <view class="case" v-for="row in records" :key="row.orderAppeal.id">
      <view class="heading">
        <text>{{ labels[row.orderAppeal.appealStatus] }}</text>
        <text class="time">{{ row.orderAppeal.appealTime }}</text>
      </view>
      <text>{{ row.orderAppeal.appealReason }}</text>
      <view v-if="row.imageUrls.length" class="images">
        <image v-for="(src, i) in row.imageUrls" :key="i" :src="src" mode="aspectFill" @click="preview(row.imageUrls,i)" />
      </view>
      <view v-if="row.orderAppeal.remarks" class="note">处理意见　{{ row.orderAppeal.remarks }}</view>
    </view>
  </view>
</template>
<script>
export default {
  props: { records: { type: Array, required: true } },
  data: () => ({ labels: { 0: '已驳回', 1: '已通过', 2: '审核中' } }),
  computed: { legacy() { return this.records[0]?.legacyImageUrls || [] } },
  methods: { preview(urls, index) { uni.previewImage({ current: urls[index], urls }) } }
}
</script>
<style scoped>
.case { padding: 24rpx 16rpx; border-bottom: 1rpx solid #ebedf0; font-size: 28rpx; line-height: 1.6; }
.heading { display:flex; justify-content:space-between; font-weight:600; margin-bottom:12rpx; }
.time,.note,.empty { font-size:24rpx; color:#667080; font-weight:400; }
.note,.empty { padding:20rpx 0; }
.images { display:flex; flex-wrap:wrap; gap:10rpx; margin-top:18rpx; }
.images image { width:116rpx; height:116rpx; border-radius:10rpx; }
</style>
