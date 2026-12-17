package com.karrecy.order.mapper;

import com.karrecy.order.domain.po.OrderMain;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.karrecy.common.exception.OrderException;

/**
 *  Mapper 接口
 */
public interface OrderMainMapper extends BaseMapper<OrderMain> {

    /** 所有状态转换都先锁同一行，直到事务结束。 */
    default OrderMain lock(Long id) {
        OrderMain order = selectOne(new LambdaQueryWrapper<OrderMain>()
                .eq(OrderMain::getId, id).last("FOR UPDATE"));
        if (order == null) {
            throw new OrderException("订单不存在");
        }
        return order;
    }

}
