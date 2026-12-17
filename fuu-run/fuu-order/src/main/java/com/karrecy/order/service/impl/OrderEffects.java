package com.karrecy.order.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.karrecy.common.core.domain.entity.UserWx;
import com.karrecy.common.utils.redis.QueueUtils;
import com.karrecy.common.utils.wx.WxHelper;
import com.karrecy.order.domain.po.OrderMain;
import com.karrecy.system.mapper.UserWxMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class OrderEffects {
    private final UserWxMapper users;
    private final WxHelper wx;

    public void notifyUser(OrderMain order, boolean toRunner, String status, String message) {
        Long recipient = toRunner ? order.getRunnerId() : order.getUserId();
        if (recipient == null || wx.getOrderTemplate().isEmpty()) return;
        afterCommit(order.getId(), () -> {
            UserWx user = users.selectOne(new LambdaQueryWrapper<UserWx>().eq(UserWx::getUid, recipient));
            if (user == null) return;
            String path = toRunner ? WxHelper.PAGE_ORDER_RUNNER + "?orderId=" : WxHelper.PAGE_ORDER_DETAIL + "?id=";
            wx.sendSubMsg(wx.buildOrderStatusData(order.getId(), order.getTag(), status, message),
                    path + order.getId(), wx.getOrderTemplate(), user.getOpenid());
        });
    }

    public void schedule(String queue, OrderMain order) {
        Long id = order.getId();
        LocalDateTime deadline = order.getDeadlineAt();
        afterCommit(id, () -> {
            long delay = Math.max(1, Duration.between(LocalDateTime.now(), deadline).toMillis());
            QueueUtils.addDelayedQueueObject(queue, id.toString(), delay, TimeUnit.MILLISECONDS);
        });
    }

    // 提交成功后才发提醒或写活跃数，失败不回滚订单。
    public void afterCommit(Long id, Runnable work) {
        Runnable run = () -> {
            try {
                work.run();
            } catch (Exception ex) {
                log.warn("订单 {} 提交后处理失败", id, ex);
            }
        };
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            run.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { run.run(); }
        });
    }
}
