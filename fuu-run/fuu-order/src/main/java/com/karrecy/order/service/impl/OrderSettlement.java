package com.karrecy.order.service.impl;

import com.karrecy.common.constant.UserConstants;
import com.karrecy.common.enums.CapitalType;
import com.karrecy.common.enums.OrderStatus;
import com.karrecy.common.enums.PayStatus;
import com.karrecy.common.enums.UserType;
import com.karrecy.common.exception.OrderException;
import com.karrecy.order.domain.po.OrderMain;
import com.karrecy.order.domain.po.OrderPayment;
import com.karrecy.order.domain.po.OrderProgress;
import com.karrecy.order.domain.po.School;
import com.karrecy.order.mapper.OrderMainMapper;
import com.karrecy.order.mapper.OrderPaymentMapper;
import com.karrecy.order.mapper.OrderProgressMapper;
import com.karrecy.order.mapper.SchoolMapper;
import com.karrecy.payment.domain.po.CapitalFlow;
import com.karrecy.payment.mapper.CapitalFlowMapper;
import com.karrecy.system.mapper.WalletMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.TreeMap;

@Service
@RequiredArgsConstructor
public class OrderSettlement {
    private final OrderMainMapper orders;
    private final OrderPaymentMapper payments;
    private final OrderProgressMapper progress;
    private final SchoolMapper schools;
    private final WalletMapper wallets;
    private final CapitalFlowMapper flows;
    private final OrderEffects effects;

    /** 按分向下取整，再按余数从大到小分配剩余的分。相同余数优先跑腿员，再代理、平台。 */
    public static void snapshot(OrderPayment payment, School school) {
        if (school == null || school.getBelongUid() == null) throw new OrderException("请先设置校区代理");
        if (!school.isShareValid()) throw new OrderException("请核对校区分成设置");
        int[] weight = {school.getProfitRunner(), school.getProfitAgent(), school.getProfitPlat()};
        int total = weight[0] + weight[1] + weight[2];
        long cents = payment.getActualPayment().movePointRight(2).longValueExact();
        long remaining = cents;
        long[] parts = new long[3];
        long[] remainder = new long[3];
        for (int i = 0; i < parts.length; i++) {
            parts[i] = cents * weight[i] / total;
            remainder[i] = cents * weight[i] % total;
            remaining -= parts[i];
        }
        while (remaining-- > 0) {
            int winner = 0;
            for (int i = 1; i < parts.length; i++) {
                if (remainder[i] > remainder[winner]) winner = i;
            }
            parts[winner]++;
            remainder[winner] = -1;
        }
        payment.setAgentId(school.getBelongUid());
        payment.setRunnerShare(BigDecimal.valueOf(parts[0], 2));
        payment.setAgentShare(BigDecimal.valueOf(parts[1], 2));
        payment.setPlatformShare(BigDecimal.valueOf(parts[2], 2));
    }

    @Transactional(rollbackFor = Exception.class)
    public void confirm(Long id, Long actor, UserType actorType) {
        OrderMain order = orders.lock(id);
        if (!order.getUserId().equals(actor) && !UserConstants.ADMIN_ID.equals(actor)) {
            throw new OrderException("没有该权限");
        }
        if (OrderStatus.COMPLETED.getCode().equals(order.getStatus())) return;
        if (!OrderStatus.DELIVERED.getCode().equals(order.getStatus())) {
            throw new OrderException("当前状态不可确认");
        }
        settle(order, actorType);
    }

    @Transactional(rollbackFor = Exception.class)
    public void autoConfirm(Long id) {
        OrderMain order = orders.lock(id);
        if (!OrderStatus.DELIVERED.getCode().equals(order.getStatus())) return;
        if (order.getDeadlineAt() != null && order.getDeadlineAt().isAfter(LocalDateTime.now())) return;
        settle(order, UserType.SYSTEM);
    }

    private void settle(OrderMain order, UserType actorType) {
        Long id = order.getId();
        OrderPayment payment = payments.selectById(id);
        if (!PayStatus.PAID.getCode().equals(payment.getPaymentStatus()) || order.getRunnerId() == null) {
            throw new OrderException("请核对支付状态和接单人");
        }
        // 已有订单尚未保存收益快照，首次完成时按原规则结算。
        if (payment.getAgentId() == null) {
            snapshot(payment, schools.selectById(order.getSchoolId()));
            payments.updateById(payment);
        }
        Map<Long, BigDecimal> credits = new TreeMap<>();
        credits.put(UserConstants.ADMIN_ID, payment.getPlatformShare());
        credits.merge(payment.getAgentId(), payment.getAgentShare(), BigDecimal::add);
        credits.merge(order.getRunnerId(), payment.getRunnerShare(), BigDecimal::add);
        for (Map.Entry<Long, BigDecimal> item : credits.entrySet()) {
            if (item.getValue().signum() > 0 && wallets.credit(item.getKey(), item.getValue()) != 1) {
                throw new OrderException("结算账户不存在，请核对校区和跑腿员钱包");
            }
        }

        CapitalFlow flow = new CapitalFlow();
        flow.setOrderId(id);
        flow.setUserId(order.getUserId());
        flow.setAgentId(payment.getAgentId());
        flow.setRunnerId(order.getRunnerId());
        flow.setProfitPlat(payment.getPlatformShare());
        flow.setProfitAgent(payment.getAgentShare());
        flow.setProfitRunner(payment.getRunnerShare());
        flow.setProfitUser(payment.getActualPayment().negate());
        flow.setType(CapitalType.ORDER_COMPLETE.getCode());
        flow.setCreateTime(LocalDateTime.now());
        flows.insert(flow);

        order.setStatus(OrderStatus.COMPLETED.getCode());
        order.setDeadlineAt(null);
        orders.updateById(order);
        OrderProgress times = progress.selectById(id);
        times.setCompletedTime(flow.getCreateTime());
        times.setCompletedType(actorType.getCode());
        progress.updateById(times);
        boolean automatic = actorType == UserType.SYSTEM;
        effects.notifyUser(order, !automatic, OrderStatus.COMPLETED.getString(),
                automatic ? "订单已自动确认完成" : "订单已确认完成");
    }
}
