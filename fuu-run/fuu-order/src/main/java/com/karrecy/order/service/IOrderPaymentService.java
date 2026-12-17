package com.karrecy.order.service;

import com.karrecy.order.domain.po.OrderPayment;
import com.baomidou.mybatisplus.extension.service.IService;

import java.math.BigDecimal;

public interface IOrderPaymentService extends IService<OrderPayment> {
    void paid(Long orderId, int cents);
    void refundResult(Long orderId, String status, int cents);
    void requestRefund(OrderPayment payment, BigDecimal amount);
}
