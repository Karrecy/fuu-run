package com.karrecy.order.service.impl;

import cn.hutool.core.util.ObjectUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.karrecy.common.config.FuuConfig;
import com.karrecy.common.constant.CacheNames;
import com.karrecy.common.constant.QueueNames;
import com.karrecy.common.core.domain.PageQuery;
import com.karrecy.common.core.domain.entity.UserWx;
import com.karrecy.common.core.domain.model.LoginUser;
import com.karrecy.common.core.page.TableDataInfo;
import com.karrecy.common.enums.*;
import com.karrecy.common.exception.OrderException;
import com.karrecy.common.helper.LoginHelper;
import com.karrecy.common.utils.BigDecimalUtils;
import com.karrecy.common.utils.StringUtils;
import com.karrecy.common.utils.redis.RedisUtils;
import com.karrecy.order.domain.dto.OrderCancelDTO;
import com.karrecy.order.domain.dto.OrderCompleteDTO;
import com.karrecy.order.domain.dto.OrderQuery;
import com.karrecy.order.domain.dto.OrderSubmitDTO;
import com.karrecy.order.domain.po.*;
import com.karrecy.order.domain.vo.AddressVO;
import com.karrecy.order.domain.vo.OrderDetailVO;
import com.karrecy.order.mapper.*;
import com.karrecy.order.service.IOrderMainService;
import com.karrecy.order.service.IOrderPaymentService;
import com.karrecy.order.util.OrderCancelRule;
import com.karrecy.payment.domain.vo.PayedVO;
import com.karrecy.payment.service.IPayService;
import com.karrecy.system.domain.po.Oss;
import com.karrecy.system.mapper.OssMapper;
import com.karrecy.system.mapper.UserWxMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;

import static com.karrecy.common.enums.OrderStatus.CANCELED;

/**
 * <p>
 *  服务实现类
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderMainServiceImpl extends ServiceImpl<OrderMainMapper, OrderMain> implements IOrderMainService {

    private final FuuConfig fuuConfig;
    private final OrderEffects effects;
    private final OrderSettlement settlement;
    private final IOrderPaymentService payments;

    private final SchoolMapper schoolMapper;
    private final UserWxMapper userWxMapper;
    private final OrderAttachmentMapper orderAttachmentMapper;
    private final OrderMainMapper orderMainMapper;
    private final OrderPaymentMapper orderPaymentMapper;
    private final OrderProgressMapper orderProgressMapper;
    private final OrderChatMapper orderChatMapper;
    private final OrderAppealMapper orderAppealMapper;

    private final IPayService payService;
    private final OssMapper ossMapper;

    @Transactional(rollbackFor = Exception.class)
    @Override
    public PayedVO submit(OrderSubmitDTO orderSubmitDTO) {
        //判断学校状态
        requireOrderFields(orderSubmitDTO);
        School schoolDB = schoolMapper.selectById(orderSubmitDTO.getSchoolId());
        if (schoolDB == null) {
            throw new OrderException("没有找到该学校");
        }
        if (ObjectUtil.equals(schoolDB.getStatus(), Status.DISABLE.getCode())) {
            log.error("当前学校:{} 已关闭，不可下单",schoolDB.getId());
            throw new OrderException("当前学校已关闭，不可下单");
        }
        //判断用户状态
        Long uid = LoginHelper.getUserId();
        UserWx userWx = userWxMapper.selectOne(new LambdaQueryWrapper<UserWx>().eq(UserWx::getUid, uid));
        if (ObjectUtil.isEmpty(userWx)) {
            log.error("该微信用户不存在，uid:{}",uid);
            throw new OrderException("该微信用户不存在");
        }
        if (ObjectUtil.isNull(userWx.getPhone())) {
            log.error("账号:{} 未绑定手机号，不可下单",userWx.getUid());
            throw new OrderException("未绑定手机号，不可下单");
        }
        if (ObjectUtil.equals(userWx.getCanOrder(),Status.DISABLE.getCode())) {
            log.error("账号:{} 被拉黑，不可下单",userWx.getUid());
            throw new OrderException("账号被拉黑，不可下单");
        }
        Integer serviceType = orderSubmitDTO.getServiceType(); // 服务类型
        //构建order基本表
        OrderMain orderMain = new OrderMain();
        orderMain.setSchoolId(schoolDB.getId()); //学校id
        orderMain.setServiceType(serviceType); //服务类型
        orderMain.setTag(orderSubmitDTO.getTag()); //tag
        orderMain.setWeight(orderSubmitDTO.getWeight()); //物品重量
        orderMain.setDetail(orderSubmitDTO.getDetail()); //订单详情
        orderMain.setGender(orderSubmitDTO.getGender()); //性别限制

        Integer isTimed = orderSubmitDTO.getIsTimed();
        orderMain.setIsTimed(isTimed); //是否指定配送时间
        //指定了配送时间
        if (ObjectUtil.equals(isTimed, Status.OK.getCode())) {
            orderMain.setSpecifiedTime(orderSubmitDTO.getSpecifiedTime()); //指定配送时间
        }
        else orderMain.setSpecifiedTime(null); //指定配送时间

        orderMain.setAutoCancelTtl(orderSubmitDTO.getAutoCancelTtl()); // 未接单自动取消时长（秒）

        BigDecimal floorPrice = schoolDB.getFloorPrice(); //当前学校的底价
        BigDecimal additionalAmount = orderSubmitDTO.getAdditionalAmount(); //追加的金额
        BigDecimal totalAmount = BigDecimalUtils.add(floorPrice, additionalAmount);
        if (totalAmount.signum() <= 0) throw new OrderException("订单金额应大于零");

        orderMain.setTotalAmount(totalAmount); //总金额
        orderMain.setStatus(OrderStatus.PENDING_PAYMENT.getCode()); //订单状态:未付款
        orderMain.setCreateTime(LocalDateTime.now());
        orderMain.setDeadlineAt(orderMain.getCreateTime().plusMinutes(fuuConfig.getPayCancelTtl())); //创建时间
        orderMain.setUserId(uid); //下单用户id
        orderMain.setRunnerId(null);

        AddressVO startAddress = orderSubmitDTO.getStartAddress();
        AddressVO endAddress = orderSubmitDTO.getEndAddress();
        if (ObjectUtil.isEmpty(endAddress)) {
            throw new OrderException("终点地址不可为空");
        }
        orderMain.setStartAddress(null); //起点
        orderMain.setEndAddress(endAddress); //终点

        orderMain.setEstimatedPrice(null);
        // 如果是帮取送订单
        if (ObjectUtil.equals(serviceType, ServiceType.PICKUP_DELIVERY.getCode())) {
            orderMain.setStartAddress(orderSubmitDTO.getStartAddress());
        }
        // 帮买订单
        else if (ObjectUtil.equals(serviceType, ServiceType.PURCHASE.getCode())) {

            orderMain.setStartAddress(startAddress == null || StringUtils.isBlank(startAddress.getLat()) ? null : startAddress);
            orderMain.setEstimatedPrice(orderSubmitDTO.getEstimatedPrice()); //预估商品价格
        }
        orderMainMapper.insert(orderMain);
        Long orderId = orderMain.getId();

        OrderPayment orderPayment = new OrderPayment();
        orderPayment.setOrderId(orderId);
        orderPayment.setAdditionalAmount(orderSubmitDTO.getAdditionalAmount()); //追加金额
        orderPayment.setActualPayment(totalAmount); //实付金额
        orderPayment.setPaymentStatus(PayStatus.UNPAID.getCode()); //付款状态 未付款
        orderPayment.setRefundPendingTime(null); //开始退款时间
        orderPayment.setRefundTime(null); //退款到账时间
        orderPayment.setIsCouponed(Status.DISABLE.getCode()); //是否使用优惠券
        orderPayment.setCouponId(null); //优惠券id
        orderPayment.setDiscountAmount(null); //优惠金额
        OrderSettlement.snapshot(orderPayment, schoolDB);
        orderPaymentMapper.insert(orderPayment);
        orderProgressMapper.insert(new OrderProgress().setOrderId(orderId));
        saveFiles(orderId, orderSubmitDTO.getAttachImages(), FileType.ADDITIONAL_IMAGES);
        saveFiles(orderId, orderSubmitDTO.getAttachFiles(), FileType.ADDITIONAL_FILES);

        PayedVO payment = payService.pay("跑腿订单", orderId, totalAmount, userWx.getOpenid());
        effects.schedule(QueueNames.ORDER_PAY_CANCEL, orderMain);
        return payment;
    }

    private void requireOrderFields(OrderSubmitDTO form) {
        if (!ServiceType.PICKUP_DELIVERY.getCode().equals(form.getServiceType())
                && !ServiceType.PURCHASE.getCode().equals(form.getServiceType())
                && !ServiceType.GENERAL_HELP.getCode().equals(form.getServiceType())) {
            throw new OrderException("请选择有效的服务类型");
        }
        if (ServiceType.PICKUP_DELIVERY.getCode().equals(form.getServiceType()) && form.getStartAddress() == null) {
            throw new OrderException("请填写取件地址");
        }
        if (form.getAdditionalAmount().signum() < 0 || form.getAdditionalAmount().stripTrailingZeros().scale() > 2) {
            throw new OrderException("追加金额应为非负数，最多两位小数");
        }
        if (form.getAutoCancelTtl() <= 0) throw new OrderException("请设置未接单取消时间");
        if (form.getGender() < 0 || form.getGender() > 2) throw new OrderException("请选择有效的性别要求");
    }

    private void saveFiles(Long id, List<Long> ids, FileType type) {
        if (ids == null || ids.isEmpty()) return;
        List<Oss> files = ossMapper.selectBatchIds(ids);
        if (files.size() != new HashSet<>(ids).size()) throw new OrderException("附件不存在，请重新上传");
        for (Oss file : files) {
            if (!type.getCode().equals(file.getType())) throw new OrderException("附件类型不正确");
            orderAttachmentMapper.insert(new OrderAttachment().setOrderId(id).setType(type.getCode())
                    .setFileName(file.getOriginalName()).setFileUrl(file.getUrl())
                    .setFileSize(file.getFileSize()).setFileType(file.getFileSuffix()));
        }
    }

    @Override
    public TableDataInfo<OrderMain> pageHall(OrderQuery orderQuery, PageQuery pageQuery) {
        LambdaQueryWrapper<OrderMain> lqm = new LambdaQueryWrapper<OrderMain>()
                .select(
                        OrderMain::getId,
                        OrderMain::getSchoolId,
                        OrderMain::getServiceType,
                        OrderMain::getStatus,
                        OrderMain::getCreateTime,
                        OrderMain::getStartAddress,
                        OrderMain::getEndAddress,
                        OrderMain::getTag,
                        OrderMain::getDetail,
                        OrderMain::getTotalAmount)
                .orderByDesc(OrderMain::getCreateTime, OrderMain::getId)
                .eq(ObjectUtil.isNotNull(orderQuery.getId()), OrderMain::getId, orderQuery.getId())
                .eq(ObjectUtil.isNotNull(orderQuery.getSchoolId()), OrderMain::getSchoolId, orderQuery.getSchoolId())
                .eq(ObjectUtil.isNotNull(orderQuery.getOrderUid()), OrderMain::getUserId, orderQuery.getOrderUid())
                .eq(ObjectUtil.isNotNull(orderQuery.getTakerUid()), OrderMain::getRunnerId, orderQuery.getTakerUid())
                .eq(ObjectUtil.isNotNull(orderQuery.getServiceType()), OrderMain::getServiceType, orderQuery.getServiceType())
                .between(orderQuery.getBeginTime() != null && orderQuery.getEndTime() != null, OrderMain::getCreateTime, orderQuery.getBeginTime(), orderQuery.getEndTime())
                .eq(ObjectUtil.isNotNull(orderQuery.getStatus()), OrderMain::getStatus, orderQuery.getStatus());

        //如果是校区管理员 只能查看自己校区
        if (LoginHelper.isSchoolAdmin()) {
            School school = schoolMapper.selectOne(new LambdaQueryWrapper<School>().eq(School::getBelongUid, LoginHelper.getUserId()));
            lqm.eq(OrderMain::getSchoolId,school.getId());
        }
        Page<OrderMain> orderMainPage = orderMainMapper.selectPage(pageQuery.build(), lqm);
        return TableDataInfo.build(orderMainPage);
    }

    @Override
    public TableDataInfo<OrderMain> pageUser(OrderQuery orderQuery, PageQuery pageQuery) {
        LambdaQueryWrapper<OrderMain> lqm = new LambdaQueryWrapper<OrderMain>()
                .select(
                        OrderMain::getId,
//                        OrderMain::getSchoolId,
                        OrderMain::getDetail,
                        OrderMain::getServiceType,
                        OrderMain::getStatus,
                        OrderMain::getCreateTime,
                        OrderMain::getStartAddress,
                        OrderMain::getEndAddress,
                        OrderMain::getTag,
                        OrderMain::getTotalAmount)
                .orderByDesc(OrderMain::getCreateTime, OrderMain::getId)
                .eq(ObjectUtil.isNotNull(orderQuery.getStatus()), OrderMain::getStatus, orderQuery.getStatus());

        if (ObjectUtil.equals(orderQuery.getOrderOrTake(),0)) {
            lqm.eq(OrderMain::getUserId,LoginHelper.getUserId());
            lqm.eq(OrderMain::getSchoolId, orderQuery.getSchoolId());

        }
        else {
            lqm.eq(OrderMain::getRunnerId,LoginHelper.getUserId());
        }

        if (ObjectUtil.isNotNull(orderQuery.getBeginTime()) && ObjectUtil.isNotNull(orderQuery.getEndTime())) {
            lqm.ge(OrderMain::getCreateTime, orderQuery.getBeginTime()).lt(OrderMain::getCreateTime, orderQuery.getEndTime());
        }
        Page<OrderMain> orderMainPage = orderMainMapper.selectPage(pageQuery.build(), lqm);
        return TableDataInfo.build(orderMainPage);
    }

    /**
     * 订单详情查询
     * @param orderId
     * @return
     */
    @Override
    public OrderDetailVO getDetail(Long orderId) {
        Long uid = LoginHelper.getUserId();
        OrderMain orderMainDB = orderMainMapper.selectById(orderId); //订单基本表
        if (orderMainDB == null) throw new OrderException("订单不存在");
        Long userId = orderMainDB.getUserId();
        LoginUser loginUser = LoginHelper.getLoginUser();
        Long runnerId = orderMainDB.getRunnerId();
        if (DeviceType.WX.getDevice().equals(loginUser.getDeviceType()) && !uid.equals(userId)) {
            UserWx viewer = userWxMapper.selectOne(new LambdaQueryWrapper<UserWx>().eq(UserWx::getUid, uid));
            if (viewer == null || !Status.OK.getCode().equals(viewer.getIsRunner())) {
                throw new OrderException("没有权限查看订单");
            }
        }

        //订单基本信息
        OrderDetailVO orderDetailVO = new OrderDetailVO();
        orderDetailVO.setOrderMain(orderMainDB);
        orderDetailVO.setHasAppeal(OrderStatus.CLOSED.getCode().equals(orderMainDB.getStatus())
                || ((OrderStatus.DELIVERED.getCode().equals(orderMainDB.getStatus())
                    || OrderStatus.COMPLETED.getCode().equals(orderMainDB.getStatus()))
                    && orderAppealMapper.selectCount(new LambdaQueryWrapper<OrderAppeal>()
                        .eq(OrderAppeal::getOrderId, orderId)) > 0));

        if (ObjectUtil.isNotNull(runnerId)) {
            UserWx runnerDB = userWxMapper.selectOne(new LambdaQueryWrapper<UserWx>().eq(UserWx::getUid,runnerId));
            orderDetailVO.setAvatarRunner(runnerDB.getAvatar());
            orderDetailVO.setNicknameRunner(runnerDB.getNickname());
        }
        UserWx userDB = userWxMapper.selectOne(new LambdaQueryWrapper<UserWx>().eq(UserWx::getUid,orderMainDB.getUserId()));
        orderDetailVO.setAvatarUser(userDB.getAvatar());
        orderDetailVO.setNicknameUser(userDB.getNickname());

        //订单流程信息
        OrderProgress orderProgressDB = orderProgressMapper.selectById(orderId);
        orderDetailVO.setProgress(orderProgressDB);
        //订单支付信息
        OrderPayment orderPaymentDB = orderPaymentMapper.selectById(orderId);
        orderDetailVO.setOrderPayment(orderPaymentDB);
        //附件图片
        List<OrderAttachment> images = new ArrayList<>();
        List<OrderAttachment> files = new ArrayList<>();
        List<OrderAttachment> proofs = new ArrayList<>();
        for (OrderAttachment item : orderAttachmentMapper.selectList(new LambdaQueryWrapper<OrderAttachment>()
                .eq(OrderAttachment::getOrderId, orderId)
                .in(OrderAttachment::getType, FileType.ADDITIONAL_IMAGES.getCode(), FileType.ADDITIONAL_FILES.getCode(),
                        FileType.COMPLETION_IMAGES.getCode()).orderByAsc(OrderAttachment::getId))) {
            if (FileType.COMPLETION_IMAGES.getCode().equals(item.getType())) proofs.add(item);
            else if (FileType.ADDITIONAL_FILES.getCode().equals(item.getType())) files.add(item);
            else images.add(item);
        }
        orderDetailVO.setAttachImages(images);
        orderDetailVO.setAttachFiles(files);
        orderDetailVO.setCompletionImages(proofs);
        return orderDetailVO;
    }

    @Override
    public PayedVO payAgain(Long orderId) {
        OrderMain order = orderMainMapper.selectById(orderId);
        Long uid = LoginHelper.getUserId();
        if (order == null || !uid.equals(order.getUserId())) throw new OrderException("请从自己的订单中继续支付");
        if (!OrderStatus.PENDING_PAYMENT.getCode().equals(order.getStatus())) {
            throw new OrderException("订单状态已改变，无法支付");
        }
        if (order.getDeadlineAt() != null && !order.getDeadlineAt().isAfter(LocalDateTime.now())) {
            throw new OrderException("支付时间已过，请重新下单");
        }
        OrderPayment payment = orderPaymentMapper.selectById(orderId);
        UserWx user = userWxMapper.selectOne(new LambdaQueryWrapper<UserWx>().eq(UserWx::getUid, uid));
        return payService.pay("跑腿订单", orderId, payment.getActualPayment(), user.getOpenid());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancel(OrderCancelDTO form) {
        Long uid = LoginHelper.getUserId();
        OrderMain order = orderMainMapper.lock(form.getOrderId());
        boolean runner = uid.equals(order.getRunnerId());
        boolean owner = uid.equals(order.getUserId());
        if (!owner && !runner && !LoginHelper.isAdmin(uid)) throw new OrderException("没有权限取消订单");
        int state = order.getStatus();
        boolean beforePickup = state == OrderStatus.PENDING_DELIVER.getCode();
        boolean inDelivery = state == OrderStatus.DELIVERING.getCode();
        if (runner && !beforePickup && !inDelivery) throw new OrderException("当前状态不可取消");
        if (state != OrderStatus.PENDING_PAYMENT.getCode() && state != OrderStatus.PENDING_ACCEPTANCE.getCode()
                && !beforePickup && !inDelivery) throw new OrderException("当前状态不可取消");

        UserType actor = LoginHelper.getUserType();
        cancelLocked(order, uid, actor, form.getCancelReason(), owner && inDelivery);
        if (runner) {
            deductCredit(uid);
            effects.notifyUser(order, false, CANCELED.getString(), "跑腿员已取消订单");
        } else if (order.getRunnerId() != null) {
            effects.notifyUser(order, true, CANCELED.getString(), owner ? "用户已取消订单" : "管理员已取消订单");
        }
    }

    private void deductCredit(Long uid) {
        userWxMapper.deductCredit(uid, fuuConfig.getCreditDeduction(), fuuConfig.getCreditLowerLimit());
    }

    private void cancelLocked(OrderMain order, Long actor, UserType actorType, String reason, boolean partial) {
        OrderProgress progress = orderProgressMapper.selectById(order.getId());
        OrderPayment payment = orderPaymentMapper.selectById(order.getId());
        if (!PayStatus.UNPAID.getCode().equals(payment.getPaymentStatus())) {
            BigDecimal paid = payment.getActualPayment();
            payments.requestRefund(payment, partial ? OrderCancelRule.calculateRefund(paid, progress.getAcceptedTime()) : paid);
        }
        order.setStatus(CANCELED.getCode());
        order.setDeadlineAt(null);
        orderMainMapper.updateById(order);
        progress.setCancelUserType(actorType.getCode());
        progress.setCancelReason(reason);
        progress.setCancelTime(LocalDateTime.now());
        progress.setCancelUserId(actor);
        orderProgressMapper.updateById(progress);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void expire(Long id, OrderStatus expected) {
        OrderMain order = orderMainMapper.lock(id);
        if (!expected.getCode().equals(order.getStatus())) return;
        if (order.getDeadlineAt() != null && order.getDeadlineAt().isAfter(LocalDateTime.now())) return;
        if (expected == OrderStatus.PENDING_PAYMENT) {
            cancelLocked(order, null, UserType.SYSTEM, "超时未付款自动取消", false);
        } else if (expected == OrderStatus.PENDING_ACCEPTANCE) {
            cancelLocked(order, null, UserType.SYSTEM, "超时未接单自动取消", false);
            effects.notifyUser(order, false, CANCELED.getString(), "超时未接单，已取消");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void accept(Long orderId) {
        OrderMain order = orderMainMapper.lock(orderId);
        if (!OrderStatus.PENDING_ACCEPTANCE.getCode().equals(order.getStatus())) {
            throw new OrderException("订单状态已更改，请重试");
        }
        if (order.getDeadlineAt() != null && !order.getDeadlineAt().isAfter(LocalDateTime.now())) {
            throw new OrderException("订单已超时");
        }
        School school = schoolMapper.selectById(order.getSchoolId());
        if (school == null || !Status.OK.getCode().equals(school.getStatus())) throw new OrderException("当前校区已暂停运营");
        Long uid = LoginHelper.getUserId();
        UserWx runner = userWxMapper.selectOne(new LambdaQueryWrapper<UserWx>().eq(UserWx::getUid, uid));
        if (runner == null || !Status.OK.getCode().equals(runner.getIsRunner())
                || !Status.OK.getCode().equals(runner.getCanTake())) throw new OrderException("当前状态不可接单");
        if (!school.getId().equals(runner.getSchoolId())) throw new OrderException("不能接受非绑定校区订单");
        if (uid.equals(order.getUserId())) throw new OrderException("自己的订单不可接单");
        if (order.getGender() != null && order.getGender() != 2 && !order.getGender().equals(runner.getGender())) {
            throw new OrderException("不符合订单的性别要求");
        }
        order.setStatus(OrderStatus.PENDING_DELIVER.getCode()).setRunnerId(uid).setDeadlineAt(null);
        orderMainMapper.updateById(order);
        OrderProgress progress = orderProgressMapper.selectById(orderId);
        progress.setAcceptedTime(LocalDateTime.now());
        orderProgressMapper.updateById(progress);
        effects.notifyUser(order, false, OrderStatus.PENDING_DELIVER.getString(), "跑腿员已接单，等待配送");
        effects.afterCommit(orderId, () -> RedisUtils.recordAU(LocalDate.now().toString(), uid.toString(), CacheNames.DAILY_AU_RUNNER));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delivery(Long orderId) {
        OrderMain order = runnerOrder(orderId, OrderStatus.PENDING_DELIVER);
        order.setStatus(OrderStatus.DELIVERING.getCode());
        orderMainMapper.updateById(order);
        OrderProgress progress = orderProgressMapper.selectById(orderId);
        progress.setDeliveringTime(LocalDateTime.now());
        orderProgressMapper.updateById(progress);
        effects.notifyUser(order, false, OrderStatus.DELIVERING.getString(), "跑腿员开始配送");
    }

    private OrderMain runnerOrder(Long id, OrderStatus expected) {
        OrderMain order = orderMainMapper.lock(id);
        if (!Objects.equals(order.getRunnerId(), LoginHelper.getUserId())) throw new OrderException("没有该权限");
        if (!expected.getCode().equals(order.getStatus())) throw new OrderException("订单状态已改变，请刷新");
        return order;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void complete(OrderCompleteDTO form) {
        Long id = form.getOrderId();
        OrderMain order = runnerOrder(id, OrderStatus.DELIVERING);
        saveProofs(form, 0);
        LocalDateTime now = LocalDateTime.now();
        order.setStatus(OrderStatus.DELIVERED.getCode()).setDeadlineAt(now.plusHours(fuuConfig.getAutoCompleteTtl()));
        orderMainMapper.updateById(order);
        OrderProgress progress = orderProgressMapper.selectById(id);
        progress.setDeliveredTime(now);
        orderProgressMapper.updateById(progress);
        effects.schedule(QueueNames.ORDER_DELIVERED_AUTO_COMPLETE, order);
        effects.notifyUser(order, false, OrderStatus.DELIVERED.getString(), "订单已送达，请及时查看凭证");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateImages(OrderCompleteDTO form) {
        runnerOrder(form.getOrderId(), OrderStatus.DELIVERED);
        long count = orderAttachmentMapper.selectCount(new LambdaQueryWrapper<OrderAttachment>()
                .eq(OrderAttachment::getOrderId, form.getOrderId())
                .eq(OrderAttachment::getType, FileType.COMPLETION_IMAGES.getCode()));
        saveProofs(form, count);
    }

    private void saveProofs(OrderCompleteDTO form, long existing) {
        List<Long> ids = form.getCompletionImages();
        if (ids == null || ids.isEmpty()) throw new OrderException("请先上传完成凭证");
        if (existing + ids.size() > fuuConfig.getCompletionImagesLimit()) {
            throw new OrderException("最多上传" + fuuConfig.getCompletionImagesLimit() + "张完成凭证");
        }
        saveFiles(form.getOrderId(), ids, FileType.COMPLETION_IMAGES);
    }

    @Override
    public void confirm(Long orderId) {
        settlement.confirm(orderId, LoginHelper.getUserId(), LoginHelper.getUserType());
    }

    @Override
    public String phone(Long orderId) {
        OrderMain orderMainDB = orderMainMapper.selectById(orderId);
        Long uid = LoginHelper.getUserId();
        //用户获取跑腿员
        if (ObjectUtil.equals(orderMainDB.getUserId(),uid)) {
            UserWx runnerDB = userWxMapper.selectOne(new LambdaQueryWrapper<UserWx>().eq(UserWx::getUid, orderMainDB.getRunnerId()));
            return runnerDB.getPhone();
        }
        //跑腿员获取用户
        else if (ObjectUtil.equals(orderMainDB.getRunnerId(),uid)) {
            UserWx userDB = userWxMapper.selectOne(new LambdaQueryWrapper<UserWx>().eq(UserWx::getUid, orderMainDB.getUserId()));
            return userDB.getPhone();
        }
        else {
            throw new OrderException("没有该权限");
        }
    }

    /**
     * 订单聊天记录分页查询
     * @param pageQuery
     * @param orderId
     * @return
     */
    @Override
    public TableDataInfo<OrderChat> pageChat(PageQuery pageQuery, Long orderId) {
        LambdaQueryWrapper<OrderChat> lqm = new LambdaQueryWrapper<OrderChat>()
                .orderByDesc(OrderChat::getCreateTime)
                .eq(OrderChat::getOrderId, orderId)
                ;
        Page<OrderChat> orderChatPage = orderChatMapper.selectPage(pageQuery.build(), lqm);
        return TableDataInfo.build(orderChatPage);
    }

    /**
     * 取消订单前置操作
     * @param orderId
     * @return
     */
    @Override
    public String cancelbefore(Long orderId) {
        OrderMain orderMainDB = orderMainMapper.selectById(orderId);
        Long uid = LoginHelper.getUserId();
        String result = "";
        if (ObjectUtil.equals(orderMainDB.getUserId(),uid)) {
            //用户取消
            if (ObjectUtil.equals(orderMainDB.getStatus(),OrderStatus.DELIVERING.getCode())) {
                OrderProgress orderProgress = orderProgressMapper.selectById(orderId);
                BigDecimal bigDecimal = OrderCancelRule.calculateRefund(orderMainDB.getTotalAmount(), orderProgress.getAcceptedTime());
                result = "此时取消预计退款￥"+bigDecimal;
            }
        } else if (ObjectUtil.equals(orderMainDB.getRunnerId(), uid)) {
            //跑腿取消
            if (ObjectUtil.equals(orderMainDB.getStatus(),OrderStatus.DELIVERING.getCode())
            || ObjectUtil.equals(orderMainDB.getStatus(),OrderStatus.PENDING_DELIVER.getCode())) {
                result = "此时取消将会扣除"+fuuConfig.getCreditDeduction()+"信用分";
            }

        } else if (LoginHelper.isAdmin(uid)) {

        }
        else {
            throw new OrderException("没有该权限");
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void refund(Long id, BigDecimal amount) {
        OrderMain order = orderMainMapper.lock(id);
        if (OrderStatus.COMPLETED.getCode().equals(order.getStatus())) throw new OrderException("已结算订单不能直接退款");
        if (OrderStatus.CLOSED.getCode().equals(order.getStatus())) throw new OrderException("请在申诉工单中处理");
        OrderPayment payment = orderPaymentMapper.selectById(id);
        payments.requestRefund(payment, amount);
        order.setStatus(CANCELED.getCode()).setDeadlineAt(null);
        orderMainMapper.updateById(order);
        OrderProgress progress = orderProgressMapper.selectById(id);
        progress.setCancelTime(LocalDateTime.now()).setCancelReason("管理员退款")
                .setCancelUserId(LoginHelper.getUserId()).setCancelUserType(LoginHelper.getUserType().getCode());
        orderProgressMapper.updateById(progress);
    }

}
