package com.karrecy.web;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.karrecy.common.config.FuuConfig;
import com.karrecy.common.core.domain.model.LoginUser;
import com.karrecy.common.core.domain.entity.UserWx;
import com.karrecy.common.utils.wx.WxHelper;
import com.karrecy.common.enums.DeviceType;
import com.karrecy.order.domain.vo.OrderAppealVO;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import com.karrecy.common.constant.QueueNames;
import com.karrecy.common.enums.OrderStatus;
import com.karrecy.common.enums.PayStatus;
import com.karrecy.common.enums.UserType;
import com.karrecy.common.exception.OrderException;
import com.karrecy.common.exception.ServiceException;
import com.karrecy.common.helper.LoginHelper;
import com.karrecy.order.domain.dto.OrderCancelDTO;
import com.karrecy.order.domain.po.*;
import com.karrecy.order.mapper.*;
import com.karrecy.order.service.impl.*;
import com.karrecy.payment.domain.po.CapitalFlow;
import com.karrecy.payment.domain.po.MoneyRecode;
import com.karrecy.payment.mapper.CapitalFlowMapper;
import com.karrecy.payment.mapper.MoneyRecodeMapper;
import com.karrecy.payment.service.IPayService;
import com.karrecy.payment.service.impl.MoneyRecodeServiceImpl;
import com.karrecy.system.domain.po.Wallet;
import com.karrecy.system.mapper.*;
import com.karrecy.system.service.IUserService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 直接验证业务服务，不启动应用，也不访问微信、Redis 或真实钱包。 */
class FuuAdminApplicationTests {
    private final OrderMainMapper orders = mock(OrderMainMapper.class);
    private final OrderPaymentMapper payments = mock(OrderPaymentMapper.class);
    private final OrderProgressMapper progress = mock(OrderProgressMapper.class);
    private final SchoolMapper schools = mock(SchoolMapper.class);
    private final WalletMapper wallets = mock(WalletMapper.class);
    private final CapitalFlowMapper flows = mock(CapitalFlowMapper.class);
    private final OrderEffects effects = mock(OrderEffects.class);
    private final IPayService channel = mock(IPayService.class);
    private final UserWxMapper users = mock(UserWxMapper.class);
    private final OrderSettlement settlement = new OrderSettlement(orders, payments, progress, schools, wallets, flows, effects);
    private final OrderPaymentServiceImpl billing = new OrderPaymentServiceImpl(orders, payments, channel, effects);
    private final OrderMain order = new OrderMain().setId(7L).setUserId(10L).setRunnerId(20L)
            .setSchoolId(4L).setStatus(OrderStatus.DELIVERED.getCode()).setAutoCancelTtl(1800);
    private final School school = new School().setBelongUid(226L).setProfitPlat(2).setProfitAgent(2).setProfitRunner(96);
    private final OrderPayment payment = new OrderPayment().setOrderId(7L).setActualPayment(new BigDecimal("3.20"))
            .setPaymentStatus(PayStatus.PAID.getCode());
    private final FuuConfig config = new FuuConfig();

    @BeforeEach void setup() {
        when(orders.lock(7L)).thenReturn(order);
        when(payments.selectById(7L)).thenReturn(payment);
        when(progress.selectById(7L)).thenReturn(new OrderProgress().setOrderId(7L));
        when(schools.selectById(4L)).thenReturn(school);
        when(wallets.credit(anyLong(), any())).thenReturn(1);
        config.setAutoCompleteTtl(24L);
    }

    @Test void everyCentIsAllocated() {
        for (int cents = 1; cents <= 1000; cents++) {
            BigDecimal amount = BigDecimal.valueOf(cents, 2);
            payment.setActualPayment(amount);
            OrderSettlement.snapshot(payment, school);
            assertEquals(amount, payment.getRunnerShare().add(payment.getAgentShare()).add(payment.getPlatformShare()));
        }
        school.setProfitRunner(0).setProfitAgent(0).setProfitPlat(0);
        assertThrows(OrderException.class, () -> OrderSettlement.snapshot(payment, school));
    }

    @Test void manualAndAutomaticConfirmationUseTheSameSnapshotOnce() {
        OrderSettlement.snapshot(payment, school);
        school.setProfitPlat(30).setBelongUid(80L);
        settlement.confirm(7L, 10L, UserType.COMMON_USER);
        settlement.autoConfirm(7L);
        settlement.confirm(7L, 10L, UserType.COMMON_USER);
        assertEquals(OrderStatus.COMPLETED.getCode(),order.getStatus());
        verify(wallets).credit(226L, new BigDecimal("0.07"));
        verify(wallets).credit(100L, new BigDecimal("0.06"));
        verify(wallets).credit(20L, new BigDecimal("3.07"));
        verify(flows).insert(any(CapitalFlow.class));
        verify(effects).notifyUser(eq(order),eq(true),eq("已完成"),anyString());
    }

    @Test void delayedCompletionSettlesLegacyOrderAndIgnoresAnEarlyTimer() {
        order.setDeadlineAt(LocalDateTime.now().plusHours(1));
        settlement.autoConfirm(7L);
        verifyNoInteractions(flows);
        order.setDeadlineAt(LocalDateTime.now().minusSeconds(1));
        settlement.autoConfirm(7L);
        settlement.autoConfirm(7L);
        verify(flows).insert(any(CapitalFlow.class));
        verify(wallets,times(3)).credit(anyLong(),any());
        verify(effects).notifyUser(eq(order),eq(false),eq("已完成"),anyString());
    }

    @Test void orderNotificationsOpenTheRecipientsPage() {
        WxHelper wx = mock(WxHelper.class);
        when(wx.getOrderTemplate()).thenReturn("order-status");
        OrderEffects event = new OrderEffects(users, wx);
        UserWx owner = new UserWx();
        owner.setOpenid("owner");
        UserWx runner = new UserWx();
        runner.setOpenid("runner");
        when(users.selectOne(any())).thenReturn(owner, runner);
        event.notifyUser(order, false, "已送达", "查看凭证");
        event.notifyUser(order, true, "已完成", "已确认");
        verify(wx).sendSubMsg(any(), eq("/pages/API/order/detail/detail?id=7"), eq("order-status"), eq("owner"));
        verify(wx).sendSubMsg(any(), eq("/pages/API/order/runner/runner?orderId=7"), eq("order-status"), eq("runner"));
    }

    @Test void repeatingPaymentNeverReopensTakenOrder() {
        payment.setPaymentStatus(0);
        order.setStatus(0);
        assertThrows(OrderException.class, () -> billing.paid(7L, 319));
        billing.paid(7L, 320);
        assertEquals(1, order.getStatus());
        assertEquals(payment.getPaymentTime().plusSeconds(1800),order.getDeadlineAt());
        order.setStatus(2);
        billing.paid(7L, 320);
        assertEquals(2, order.getStatus());
        verify(effects).schedule(QueueNames.ORDER_PENDING_ACCEPT_CANCEL,order);
    }

    private OrderMainServiceImpl orderService() {
        return new OrderMainServiceImpl(config,effects,settlement,billing,schools,
                users,mock(OrderAttachmentMapper.class),orders,payments,progress,mock(OrderChatMapper.class),mock(OrderAppealMapper.class),
                channel,mock(OssMapper.class));
    }

    @Test void continuingPaymentRequiresAnUnexpiredOrderFromTheBuyer() {
        OrderMainServiceImpl service = orderService();
        order.setStatus(0).setRunnerId(null).setDeadlineAt(LocalDateTime.now().plusMinutes(5));
        when(orders.selectById(7L)).thenReturn(order);
        UserWx user = new UserWx();
        user.setOpenid("buyer");
        when(users.selectOne(any())).thenReturn(user);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(20L);
            assertThrows(OrderException.class, () -> service.payAgain(7L));
            login.when(LoginHelper::getUserId).thenReturn(10L);
            service.payAgain(7L);
            order.setDeadlineAt(LocalDateTime.now().minusMinutes(1));
            assertThrows(OrderException.class, () -> service.payAgain(7L));
        }
        verify(channel).pay("跑腿订单", 7L, payment.getActualPayment(), "buyer");
    }

    @Test void userCanCancelAnUnpaidOrderAndLatePaymentRefundsOnlyOnce() {
        order.setStatus(0).setRunnerId(null);
        payment.setPaymentStatus(0);
        OrderMainServiceImpl service = orderService();
        OrderCancelDTO cancel = new OrderCancelDTO();
        cancel.setOrderId(7L);
        cancel.setCancelReason("计划变更");
        try (MockedStatic<LoginHelper> login=mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(10L);
            login.when(LoginHelper::getUserType).thenReturn(UserType.COMMON_USER);
            service.cancel(cancel);
            service.expire(7L, OrderStatus.PENDING_PAYMENT);
            verify(orders).updateById(order);
        }
        assertEquals(5,order.getStatus());
        verifyNoInteractions(channel);
        billing.paid(7L,320);
        billing.paid(7L,320);
        assertEquals(5,order.getStatus());
        verify(channel).refund(7L,payment.getActualPayment(),payment.getActualPayment());
    }

    @Test void onlyVerifiedRefundSuccessSetsArrivalTime() {
        BigDecimal amount=new BigDecimal("2.24");
        billing.requestRefund(payment,amount);
        assertThrows(OrderException.class, () -> billing.requestRefund(payment,amount));
        assertThrows(OrderException.class, () -> billing.refundResult(7L,"SUCCESS",320));
        billing.refundResult(7L,"ABNORMAL",224);
        assertEquals(4,payment.getPaymentStatus());
        assertNull(payment.getRefundTime());
        billing.refundResult(7L,"SUCCESS",224);
        billing.refundResult(7L,"SUCCESS",224);
        assertEquals(3,payment.getPaymentStatus());
        assertEquals(amount,payment.getRefundAmount());
        assertNotNull(payment.getRefundTime());
        verify(effects).notifyUser(eq(order),eq(false),eq("退款成功"),anyString());
    }

    @Test void evidenceStaysWithItsAppealAndLegacyFilesOnlyAppearOnce() {
        OrderAppealMapper appeals = mock(OrderAppealMapper.class);
        OrderAttachmentMapper attachments = mock(OrderAttachmentMapper.class);
        OrderAppealServiceImpl service = new OrderAppealServiceImpl(appeals, orders, payments,
                attachments, users, mock(OssMapper.class), billing, effects, config);
        when(orders.selectById(7L)).thenReturn(order);
        when(appeals.selectList(any())).thenReturn(Arrays.asList(
                new OrderAppeal().setId(12L), new OrderAppeal().setId(11L)));
        when(attachments.selectList(any())).thenReturn(Arrays.asList(
                new OrderAttachment().setFileUrl("legacy"),
                new OrderAttachment().setAppealId(11L).setFileUrl("first"),
                new OrderAttachment().setAppealId(12L).setFileUrl("second")));
        LoginUser user = new LoginUser();
        user.setDeviceType(DeviceType.WX.getDevice());
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(10L);
            login.when(LoginHelper::getLoginUser).thenReturn(user);
            login.when(LoginHelper::getUserId).thenReturn(30L);
            assertThrows(OrderException.class, () -> service.getListByOrderId(7L));
            login.when(LoginHelper::getUserId).thenReturn(10L);
            List<OrderAppealVO> result = service.getListByOrderId(7L);
            assertEquals(Collections.singletonList("second"), result.get(0).getImageUrls());
            assertEquals(Collections.singletonList("first"), result.get(1).getImageUrls());
            assertEquals(Collections.singletonList("legacy"), result.get(0).getLegacyImageUrls());
            assertNull(result.get(1).getLegacyImageUrls());
        }
    }

    @Test void approvedAppealStartsOneFullRefundAndDoesNotSettle() {
        order.setStatus(11);
        config.setCreditDeduction(2);
        config.setCreditLowerLimit(0);
        OrderAppealMapper appeals = mock(OrderAppealMapper.class);
        when(appeals.selectById(12L)).thenReturn(new OrderAppeal().setId(12L).setOrderId("7").setAppealStatus(2));
        when(appeals.update(isNull(), any())).thenReturn(1, 0);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), OrderAppeal.class);
        OrderAppealServiceImpl service = new OrderAppealServiceImpl(appeals, orders, payments,
                mock(OrderAttachmentMapper.class), users, mock(OssMapper.class), billing, effects, config);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(100L);
            login.when(LoginHelper::getUserType).thenReturn(UserType.SUPER_ADMIN);
            OrderAppeal decision = new OrderAppeal().setId(12L).setAppealStatus(1);
            service.handle(decision);
            assertThrows(OrderException.class, () -> service.handle(decision));
        }
        verify(channel).refund(7L, payment.getActualPayment(), payment.getActualPayment());
        assertEquals(PayStatus.REFUND_IN_PROGRESS.getCode(), payment.getPaymentStatus());
        settlement.autoConfirm(7L);
        verifyNoInteractions(flows);
    }

    @Test void rejectingAnAppealRestoresDeliveryWithoutStartingARefund() {
        order.setStatus(11);
        OrderAppealMapper appeals=mock(OrderAppealMapper.class);
        when(appeals.selectById(11L)).thenReturn(new OrderAppeal().setId(11L).setOrderId("7").setAppealStatus(2));
        when(appeals.update(isNull(),any())).thenReturn(1);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(),"test"),OrderAppeal.class);
        OrderAppealServiceImpl service=new OrderAppealServiceImpl(appeals,orders,payments,
                mock(OrderAttachmentMapper.class),users,mock(OssMapper.class),billing,effects,config);
        try (MockedStatic<LoginHelper> login=mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(100L);
            login.when(LoginHelper::getUserType).thenReturn(UserType.SUPER_ADMIN);
            service.handle(new OrderAppeal().setId(11L).setAppealStatus(0).setRemarks("已核实送达"));
        }
        assertEquals(4,order.getStatus());
        assertTrue(order.getDeadlineAt().isAfter(LocalDateTime.now()));
        verify(effects).schedule(QueueNames.ORDER_DELIVERED_AUTO_COMPLETE,order);
        verifyNoInteractions(channel);
        verify(payments,never()).updateById(any());
    }

    @Test void withdrawalAuditsOnlyPendingApplicationsAndUsesTheApplicantWallet() {
        MoneyRecodeMapper requests=mock(MoneyRecodeMapper.class);
        MoneyRecodeServiceImpl service=new MoneyRecodeServiceImpl(requests,wallets,flows,mock(IUserService.class));
        MoneyRecode application=new MoneyRecode().setId(6L).setUid(20L).setCash(BigDecimal.TEN).setStatus(2)
                .setType(UserType.RUNNER_USER.getCode());
        MoneyRecode decision=new MoneyRecode().setId(6L).setStatus(1);
        Wallet w=new Wallet().setUid(20L).setBalance(BigDecimal.ONE).setWithdrawn(BigDecimal.ZERO);
        when(requests.selectOne(any())).thenReturn(application);
        when(wallets.lock(20L)).thenReturn(w);
        try (MockedStatic<LoginHelper> login=mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(100L);
            assertThrows(ServiceException.class, () -> service.handle(decision));
            verifyNoInteractions(flows);
            w.setBalance(BigDecimal.TEN);
            service.handle(decision);
            assertThrows(ServiceException.class, () -> service.handle(decision));
        }
        assertEquals(BigDecimal.ZERO,w.getBalance());
        assertEquals(BigDecimal.TEN,w.getWithdrawn());
        verify(flows).insert(any(CapitalFlow.class));
    }
}
