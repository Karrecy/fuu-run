package com.karrecy.order.domain.vo;

import com.karrecy.order.domain.po.OrderAppeal;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 订单申诉返回体
 */
@Data
public class OrderAppealVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private OrderAppeal orderAppeal;

    private List<String> imageUrls;
    private List<String> legacyImageUrls;

}
