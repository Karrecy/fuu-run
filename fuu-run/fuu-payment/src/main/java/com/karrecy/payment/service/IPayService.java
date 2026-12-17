package com.karrecy.payment.service;

import com.github.binarywang.wxpay.bean.notify.WxPayNotifyV3Result;
import com.github.binarywang.wxpay.bean.notify.WxPayRefundNotifyV3Result;
import com.github.binarywang.wxpay.exception.WxPayException;
import com.karrecy.payment.domain.vo.PayedVO;

import javax.servlet.http.HttpServletRequest;
import java.math.BigDecimal;

public interface IPayService {
    PayedVO pay(String desc, Long orderId, BigDecimal totalAmount, String openid);
    void refund(Long orderId, BigDecimal totalAmount, BigDecimal refundAmount);
    WxPayNotifyV3Result.DecryptNotifyResult parsePayment(String body, HttpServletRequest request) throws WxPayException;
    WxPayRefundNotifyV3Result.DecryptNotifyResult parseRefund(String body, HttpServletRequest request) throws WxPayException;
}
