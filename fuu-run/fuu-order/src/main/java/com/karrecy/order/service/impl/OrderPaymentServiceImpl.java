package com.karrecy.order.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.karrecy.common.constant.CacheNames;
import com.karrecy.common.constant.QueueNames;
import com.karrecy.common.enums.OrderStatus;
import com.karrecy.common.enums.PayStatus;
import com.karrecy.common.exception.OrderException;
import com.karrecy.common.utils.redis.RedisUtils;
import com.karrecy.order.domain.po.OrderMain;
import com.karrecy.order.domain.po.OrderPayment;
import com.karrecy.order.mapper.OrderMainMapper;
import com.karrecy.order.mapper.OrderPaymentMapper;
import com.karrecy.order.service.IOrderPaymentService;
import com.karrecy.payment.service.IPayService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class OrderPaymentServiceImpl extends ServiceImpl<OrderPaymentMapper, OrderPayment> implements IOrderPaymentService {
    private final OrderMainMapper orders;
    private final OrderPaymentMapper payments;
    private final IPayService channel;
    private final OrderEffects effects;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void paid(Long id, int cents) {
        OrderMain order = orders.lock(id);
        OrderPayment payment = payments.selectById(id);
        if (payment.getActualPayment().compareTo(BigDecimal.valueOf(cents, 2)) != 0) {
            throw new OrderException("支付金额与订单不一致");
        }
        if (!PayStatus.UNPAID.getCode().equals(payment.getPaymentStatus())) return;
        LocalDateTime now = LocalDateTime.now();
        payment.setPaymentTime(now);
        payment.setPaymentStatus(PayStatus.PAID.getCode());
        // 本地超时或取消之后才收到成功通知，保留取消状态，按原单全退。
        if (OrderStatus.CANCELED.getCode().equals(order.getStatus())) {
            requestRefund(payment, payment.getActualPayment());
            return;
        }
        if (!OrderStatus.PENDING_PAYMENT.getCode().equals(order.getStatus())) {
            throw new OrderException("请核对订单与支付状态");
        }
        payments.updateById(payment);
        order.setStatus(OrderStatus.PENDING_ACCEPTANCE.getCode());
        order.setDeadlineAt(now.plusSeconds(order.getAutoCancelTtl()));
        orders.updateById(order);
        effects.schedule(QueueNames.ORDER_PENDING_ACCEPT_CANCEL, order);
        effects.afterCommit(id, () -> RedisUtils.recordAU(now.toLocalDate().toString(),
                order.getUserId().toString(), CacheNames.DAILY_AU_USER));
    }

    /** 调用方已在当前事务内锁定订单。原单号同时作为唯一退款单号。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestRefund(OrderPayment payment, BigDecimal amount) {
        if (!PayStatus.PAID.getCode().equals(payment.getPaymentStatus())) {
            throw new OrderException("仅已支付且未申请退款的订单可以退款");
        }
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2
                || amount.compareTo(payment.getActualPayment()) > 0) {
            throw new OrderException("请填写不超过实付金额的有效退款金额");
        }
        payment.setRefundAmount(amount);
        payment.setRefundPendingTime(LocalDateTime.now());
        payment.setPaymentStatus(PayStatus.REFUND_IN_PROGRESS.getCode());
        payments.updateById(payment);
        channel.refund(payment.getOrderId(), payment.getActualPayment(), amount);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void refundResult(Long id, String status, int cents) {
        OrderMain order = orders.lock(id);
        OrderPayment payment = payments.selectById(id);
        if (PayStatus.REFUNDED.getCode().equals(payment.getPaymentStatus())) return;
        if (payment.getRefundPendingTime() == null) throw new OrderException("请核对退款申请");
        BigDecimal amount = BigDecimal.valueOf(cents, 2);
        if (cents <= 0 || amount.compareTo(payment.getActualPayment()) > 0
                || (payment.getRefundAmount() != null && payment.getRefundAmount().compareTo(amount) != 0)) {
            throw new OrderException("退款金额与申请不一致");
        }
        if ("SUCCESS".equals(status)) {
            payment.setPaymentStatus(PayStatus.REFUNDED.getCode());
            payment.setRefundTime(LocalDateTime.now());
            payment.setRefundAmount(amount);
            payments.updateById(payment);
            effects.notifyUser(order, false, "退款成功", "退款已原路退回");
        } else if ("CLOSED".equals(status) || "ABNORMAL".equals(status)) {
            payment.setPaymentStatus(PayStatus.REFUND_FAILED.getCode());
            payments.updateById(payment);
        }
    }
}
