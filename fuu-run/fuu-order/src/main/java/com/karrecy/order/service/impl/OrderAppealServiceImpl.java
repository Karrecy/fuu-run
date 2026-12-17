package com.karrecy.order.service.impl;

import cn.hutool.core.util.ObjectUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.karrecy.common.config.FuuConfig;
import com.karrecy.common.core.domain.model.LoginUser;
import com.karrecy.common.enums.*;
import com.karrecy.common.exception.OrderException;
import com.karrecy.common.helper.LoginHelper;
import com.karrecy.order.domain.dto.OrderAppealDTO;
import com.karrecy.order.domain.po.OrderAppeal;
import com.karrecy.order.domain.po.OrderAttachment;
import com.karrecy.order.domain.po.OrderMain;
import com.karrecy.order.domain.po.OrderPayment;
import com.karrecy.order.domain.vo.OrderAppealVO;
import com.karrecy.order.mapper.OrderAppealMapper;
import com.karrecy.order.mapper.OrderAttachmentMapper;
import com.karrecy.order.mapper.OrderMainMapper;
import com.karrecy.order.mapper.OrderPaymentMapper;
import com.karrecy.order.service.IOrderAppealService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.karrecy.common.constant.QueueNames;
import com.karrecy.order.service.IOrderPaymentService;
import com.karrecy.system.domain.po.Oss;
import com.karrecy.system.mapper.OssMapper;
import com.karrecy.system.mapper.UserWxMapper;
import lombok.RequiredArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

/**
 * <p>
 *  服务实现类
 * </p>
 */
@Service
@RequiredArgsConstructor
public class OrderAppealServiceImpl extends ServiceImpl<OrderAppealMapper, OrderAppeal> implements IOrderAppealService {

    private final OrderAppealMapper orderAppealMapper;
    private final OrderMainMapper orderMainMapper;
    private final OrderPaymentMapper orderPaymentMapper;
    private final OrderAttachmentMapper orderAttachmentMapper;
    private final UserWxMapper userWxMapper;
    private final OssMapper ossMapper;

    private final IOrderPaymentService payments;
    private final OrderEffects effects;
    private final FuuConfig fuuConfig;

    /**
     * 提交申诉
     * @param orderAppealDTO
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submit(OrderAppealDTO orderAppealDTO) {
        //判断用户权限
        Long uid = LoginHelper.getUserId();
        OrderMain orderMainDB = orderMainMapper.lock(orderAppealDTO.getOrderId());
        if (!OrderStatus.DELIVERED.getCode().equals(orderMainDB.getStatus())) {
            throw new OrderException("只有已送达且未确认的订单可以申诉");
        }
        if (!ObjectUtil.equals(orderMainDB.getUserId(),uid)) {
            throw new OrderException("没有该权限");
        }
        //是否有审核中 或者 审核通过的 存在就return
        List<OrderAppeal> orderAppealsDB = orderAppealMapper.selectList(new LambdaQueryWrapper<OrderAppeal>()
                .eq(OrderAppeal::getOrderId,orderAppealDTO.getOrderId())
                .in(OrderAppeal::getAppealStatus,Status.PENDING.getCode(),Status.OK.getCode()));
        if (ObjectUtil.isNotEmpty(orderAppealsDB)) {
            throw new OrderException("已存在申诉，不可重复提交");
        }
        OrderAppeal orderAppeal = new OrderAppeal();
        orderAppeal.setOrderId(String.valueOf(orderAppealDTO.getOrderId()));
        orderAppeal.setSchoolId(orderMainDB.getSchoolId());
        orderAppeal.setAppealReason(orderAppealDTO.getAppealReason());
        orderAppeal.setAppealStatus(Status.PENDING.getCode());
        orderAppeal.setAppealTime(LocalDateTime.now());
        orderAppeal.setUpdateId(uid);
        orderAppeal.setUpdateTime(LocalDateTime.now());
        orderAppeal.setUpdateType(UserType.COMMON_USER.getCode());
        orderAppealMapper.insert(orderAppeal);
        if (ObjectUtil.isNotEmpty(orderAppealDTO.getOssAppealList())) {
            List<Oss> ossesDB = ossMapper.selectBatchIds(orderAppealDTO.getOssAppealList());
            if (ossesDB.size() != new HashSet<>(orderAppealDTO.getOssAppealList()).size()) {
                throw new OrderException("申诉凭证不存在，请重新上传");
            }
            for (Oss oss : ossesDB) {
                if (!FileType.APPEAL_IMAGES.getCode().equals(oss.getType())) {
                    throw new OrderException("请选择申诉图片");
                }
                OrderAttachment orderAttachment = new OrderAttachment();
                orderAttachment.setOrderId(orderAppealDTO.getOrderId());
                orderAttachment.setFileType(oss.getFileSuffix());
                orderAttachment.setFileName(oss.getFileName());
                orderAttachment.setFileSize(oss.getFileSize());
                orderAttachment.setFileUrl(oss.getUrl());
                orderAttachment.setAppealId(orderAppeal.getId());
                orderAttachment.setType(FileType.APPEAL_IMAGES.getCode());
                orderAttachmentMapper.insert(orderAttachment);
            }
        }

        orderMainDB.setStatus(OrderStatus.CLOSED.getCode());
        orderMainDB.setDeadlineAt(null);
        orderMainMapper.updateById(orderMainDB);

    }

    /**
     * 根据orderId查询申诉
     * @param orderId
     * @return
     */
    @Override
    public List<OrderAppealVO> getListByOrderId(Long orderId) {
        //校验用户权限
        Long uid = LoginHelper.getUserId();
        OrderMain orderMainDB = orderMainMapper.selectById(orderId);
        if (ObjectUtil.isNull(orderMainDB)) {
            throw new OrderException("订单不存在");
        }
        LoginUser loginUser = LoginHelper.getLoginUser();
        if (DeviceType.WX.getDevice().equals(loginUser.getDeviceType())) {
            if (!ObjectUtil.equals(orderMainDB.getUserId(),uid) && !ObjectUtil.equals(orderMainDB.getRunnerId(),uid)){
                throw new OrderException("没有该权限");
            }
        }

        List<OrderAppealVO> orderAppealVOS = new ArrayList<>();
        List<OrderAppeal> orderAppealsDB = orderAppealMapper.selectList(new LambdaQueryWrapper<OrderAppeal>()
                .eq(OrderAppeal::getOrderId, orderId)
                .orderByDesc(OrderAppeal::getAppealTime));
        if (orderAppealsDB.isEmpty()) return orderAppealVOS;
        List<OrderAttachment> evidence = orderAttachmentMapper.selectList(new LambdaQueryWrapper<OrderAttachment>()
                .eq(OrderAttachment::getOrderId, orderId)
                .eq(OrderAttachment::getType, FileType.APPEAL_IMAGES.getCode())
                .orderByAsc(OrderAttachment::getId));
        Map<Long, List<String>> grouped = new HashMap<>();
        List<String> unassigned = new ArrayList<>();
        for (OrderAttachment item : evidence) {
            if (item.getAppealId() == null) unassigned.add(item.getFileUrl());
            else grouped.computeIfAbsent(item.getAppealId(), key -> new ArrayList<>()).add(item.getFileUrl());
        }
        for (OrderAppeal row : orderAppealsDB) {
            OrderAppealVO view = new OrderAppealVO();
            view.setOrderAppeal(row);
            view.setImageUrls(grouped.getOrDefault(row.getId(), Collections.emptyList()));
            if (orderAppealVOS.isEmpty() && !unassigned.isEmpty()) view.setLegacyImageUrls(unassigned);
            orderAppealVOS.add(view);
        }
        return orderAppealVOS;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handle(OrderAppeal decision) {
        OrderAppeal original = orderAppealMapper.selectById(decision.getId());
        if (original == null) throw new OrderException("申诉不存在");
        Long id = Long.valueOf(original.getOrderId());
        OrderMain order = orderMainMapper.lock(id);
        if (!OrderStatus.CLOSED.getCode().equals(order.getStatus())
                || !Status.PENDING.getCode().equals(original.getAppealStatus())) {
            throw new OrderException("申诉状态已变更，请刷新后查看");
        }
        boolean approved = Status.OK.getCode().equals(decision.getAppealStatus());
        if (!approved && !Status.DISABLE.getCode().equals(decision.getAppealStatus())) {
            throw new OrderException("请选择通过或驳回");
        }
        if (!approved && org.apache.commons.lang3.StringUtils.isBlank(decision.getRemarks())) {
            throw new OrderException("请填写驳回原因");
        }
        // 按申请编号及原状态更新，重复审核不能再次退款或扣分。
        int changed = orderAppealMapper.update(null, new LambdaUpdateWrapper<OrderAppeal>()
                .eq(OrderAppeal::getId, original.getId())
                .eq(OrderAppeal::getAppealStatus, Status.PENDING.getCode())
                .set(OrderAppeal::getAppealStatus, decision.getAppealStatus())
                .set(OrderAppeal::getRemarks, decision.getRemarks())
                .set(OrderAppeal::getUpdateTime, LocalDateTime.now())
                .set(OrderAppeal::getUpdateId, LoginHelper.getUserId())
                .set(OrderAppeal::getUpdateType, LoginHelper.getUserType().getCode()));
        if (changed != 1) throw new OrderException("申诉已处理");
        if (approved) {
            OrderPayment payment = orderPaymentMapper.selectById(id);
            payments.requestRefund(payment, payment.getActualPayment());
            if (order.getRunnerId() != null) userWxMapper.deductCredit(order.getRunnerId(), fuuConfig.getCreditDeduction(), fuuConfig.getCreditLowerLimit());
            effects.notifyUser(order, false, "申诉已通过", "正在全额退款中");
        } else {
            // 驳回后给用户完整的确认时间，原来的延迟任务会校验新截止时间。
            order.setStatus(OrderStatus.DELIVERED.getCode());
            order.setDeadlineAt(LocalDateTime.now().plusHours(fuuConfig.getAutoCompleteTtl()));
            orderMainMapper.updateById(order);
            effects.schedule(QueueNames.ORDER_DELIVERED_AUTO_COMPLETE, order);
            effects.notifyUser(order, false, "申诉已驳回", decision.getRemarks());
        }
    }
}
