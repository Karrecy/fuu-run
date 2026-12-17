package com.karrecy.order.listener;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.karrecy.common.constant.QueueNames;
import com.karrecy.common.enums.OrderStatus;
import com.karrecy.common.utils.redis.QueueUtils;
import com.karrecy.order.domain.po.OrderMain;
import com.karrecy.order.service.IOrderMainService;
import com.karrecy.order.service.impl.OrderSettlement;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
@Slf4j
@RequiredArgsConstructor
public class OrderListener {
    private final IOrderMainService orders;
    private final OrderSettlement settlement;

    @EventListener(ApplicationReadyEvent.class)
    public void subscribe() {
        listen(QueueNames.ORDER_PAY_CANCEL, OrderStatus.PENDING_PAYMENT);
        listen(QueueNames.ORDER_PENDING_ACCEPT_CANCEL, OrderStatus.PENDING_ACCEPTANCE);
        listen(QueueNames.ORDER_DELIVERED_AUTO_COMPLETE, OrderStatus.DELIVERED);
    }

    private void listen(String queue, OrderStatus expected) {
        // 旧版队列中的订单号既有数字也有字符串。
        QueueUtils.subscribeBlockingQueue(queue, (Object value) -> {
            try {
                process(Long.valueOf(value.toString()), expected);
            } catch (Exception e) {
                log.error("订单超时任务未完成，队列 {}，订单 {}", queue, value, e);
            }
        }, true);
    }

    private void process(Long id, OrderStatus expected) {
        if (expected == OrderStatus.DELIVERED) settlement.autoConfirm(id);
        else orders.expire(id, expected);
    }

    // Redis 投递失败、服务重启或超时事务回滚时，按相同截止时间补处理。
    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    public void recoverDueOrders() {
        for (OrderMain order : orders.list(new LambdaQueryWrapper<OrderMain>()
                .select(OrderMain::getId, OrderMain::getStatus)
                .le(OrderMain::getDeadlineAt, LocalDateTime.now())
                .in(OrderMain::getStatus, OrderStatus.PENDING_PAYMENT.getCode(),
                        OrderStatus.PENDING_ACCEPTANCE.getCode(), OrderStatus.DELIVERED.getCode())
                .orderByAsc(OrderMain::getDeadlineAt).last("LIMIT 100"))) {
            try {
                if (OrderStatus.DELIVERED.getCode().equals(order.getStatus())) settlement.autoConfirm(order.getId());
                else orders.expire(order.getId(), OrderStatus.PENDING_PAYMENT.getCode().equals(order.getStatus())
                        ? OrderStatus.PENDING_PAYMENT : OrderStatus.PENDING_ACCEPTANCE);
            } catch (Exception ex) {
                log.error("补处理订单 {} 失败", order.getId(), ex);
            }
        }
    }
}
