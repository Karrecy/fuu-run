package com.karrecy.admin.controller.pay;

import cn.dev33.satoken.annotation.SaIgnore;
import com.github.binarywang.wxpay.bean.notify.WxPayNotifyV3Result;
import com.github.binarywang.wxpay.bean.notify.WxPayRefundNotifyV3Result;
import com.karrecy.order.service.IOrderPaymentService;
import com.karrecy.payment.service.IPayService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;

@Slf4j
@RestController
@RequestMapping("/notify")
@RequiredArgsConstructor
public class PayNotifyController {
    private final IPayService channel;
    private final IOrderPaymentService payments;

    @SaIgnore
    @PostMapping("/payNotify")
    public ResponseEntity<Void> paySuccessNotify(@RequestBody String body, HttpServletRequest request) {
        try {
            WxPayNotifyV3Result.DecryptNotifyResult result = channel.parsePayment(body, request);
            if ("SUCCESS".equals(result.getTradeState())) {
                payments.paid(Long.valueOf(result.getOutTradeNo()), result.getAmount().getTotal());
            }
            return ResponseEntity.noContent().build();
        } catch (Exception e) {
            log.error("支付回调未完成，等待渠道重试", e);
            return ResponseEntity.status(500).build();
        }
    }

    @SaIgnore
    @PostMapping("/refundNotify")
    public ResponseEntity<Void> refundNotify(@RequestBody String body, HttpServletRequest request) {
        try {
            WxPayRefundNotifyV3Result.DecryptNotifyResult result = channel.parseRefund(body, request);
            payments.refundResult(Long.valueOf(result.getOutTradeNo()), result.getRefundStatus(), result.getAmount().getRefund());
            return ResponseEntity.noContent().build();
        } catch (Exception e) {
            log.error("退款回调未完成，等待渠道重试", e);
            return ResponseEntity.status(500).build();
        }
    }
}
