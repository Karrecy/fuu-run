package com.karrecy.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.karrecy.common.core.domain.entity.User;
import com.karrecy.common.enums.CapitalType;
import com.karrecy.common.enums.Status;
import com.karrecy.common.enums.UserType;
import com.karrecy.common.exception.ServiceException;
import com.karrecy.common.helper.LoginHelper;
import com.karrecy.payment.domain.po.CapitalFlow;
import com.karrecy.payment.domain.po.MoneyRecode;
import com.karrecy.payment.mapper.CapitalFlowMapper;
import com.karrecy.payment.mapper.MoneyRecodeMapper;
import com.karrecy.payment.service.IMoneyRecodeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.karrecy.system.domain.po.Wallet;
import com.karrecy.system.mapper.WalletMapper;
import com.karrecy.system.service.IUserService;
import lombok.RequiredArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * <p>
 * 提现审核表 服务实现类
 * </p>
 */
@Service
@RequiredArgsConstructor
public class MoneyRecodeServiceImpl extends ServiceImpl<MoneyRecodeMapper, MoneyRecode> implements IMoneyRecodeService {

    private final MoneyRecodeMapper moneyRecodeMapper;
    private final WalletMapper walletMapper;
    private final CapitalFlowMapper capitalFlowMapper;
    private final IUserService userService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submit(MoneyRecode request) {
        Long uid = LoginHelper.getUserId();
        if (request.getCash() == null || request.getCash().signum() <= 0
                || request.getCash().stripTrailingZeros().scale() > 2) {
            throw new ServiceException("请填写大于零且最多两位小数的提现金额");
        }
        // 同一钱包串行检查，审核期间最多保留一笔申请。
        Wallet wallet = walletMapper.lock(uid);
        if (wallet == null || wallet.getBalance().compareTo(request.getCash()) < 0) {
            throw new ServiceException("余额不足");
        }
        if (moneyRecodeMapper.selectCount(new LambdaQueryWrapper<MoneyRecode>()
                .eq(MoneyRecode::getUid, uid).eq(MoneyRecode::getStatus, Status.PENDING.getCode())) > 0) {
            throw new ServiceException("有正在处理的提现申请");
        }
        User user = userService.selectUserByUid(uid);
        LocalDateTime now = LocalDateTime.now();
        request.setId(null).setUid(uid).setType(user.getUserType()).setStatus(Status.PENDING.getCode())
                .setCreateTime(now).setUpdateTime(now).setUpdateId(uid);
        moneyRecodeMapper.insert(request);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handle(MoneyRecode decision) {
        boolean approve = Status.OK.getCode().equals(decision.getStatus());
        if (!approve && !Status.DISABLE.getCode().equals(decision.getStatus())) {
            throw new ServiceException("请选择通过或驳回");
        }
        if (!approve && com.karrecy.common.utils.StringUtils.isBlank(decision.getFeedback())) {
            throw new ServiceException("请填写驳回原因");
        }
        MoneyRecode request = moneyRecodeMapper.selectOne(new LambdaQueryWrapper<MoneyRecode>()
                .eq(MoneyRecode::getId, decision.getId()).last("FOR UPDATE"));
        if (request == null || !Status.PENDING.getCode().equals(request.getStatus())) {
            throw new ServiceException("提现申请不存在或已处理");
        }
        LocalDateTime now = LocalDateTime.now();
        if (approve) {
            Wallet wallet = walletMapper.lock(request.getUid());
            if (wallet == null || request.getCash().signum() <= 0 || wallet.getBalance().compareTo(request.getCash()) < 0) {
                throw new ServiceException("可用余额不足，请核对申请");
            }
            CapitalFlow flow = new CapitalFlow().setCreateTime(now).setProfitPlat(request.getCash().negate());
            if (UserType.RUNNER_USER.getCode().equals(request.getType())) {
                flow.setType(CapitalType.RECODE_RUNNER.getCode()).setRunnerId(request.getUid()).setProfitRunner(request.getCash());
            } else if (UserType.SCHOOL_AGENT.getCode().equals(request.getType())) {
                flow.setType(CapitalType.RECODE_AGENT.getCode()).setAgentId(request.getUid()).setProfitAgent(request.getCash());
            } else {
                throw new ServiceException("提现身份不正确");
            }
            wallet.setBalance(wallet.getBalance().subtract(request.getCash()));
            wallet.setWithdrawn(wallet.getWithdrawn().add(request.getCash()));
            wallet.setUpdateTime(now);
            walletMapper.updateById(wallet);
            capitalFlowMapper.insert(flow);
        }
        request.setStatus(decision.getStatus()).setFeedback(decision.getFeedback())
                .setUpdateId(LoginHelper.getUserId()).setUpdateTime(now);
        moneyRecodeMapper.updateById(request);
    }

    @Override
    public MoneyRecode lastRecodeByUid(Long userId) {
        return moneyRecodeMapper.selectOne(new LambdaQueryWrapper<MoneyRecode>()
                .orderByDesc(MoneyRecode::getCreateTime).last("limit 1")
                .eq(MoneyRecode::getUid, userId));
    }
}
