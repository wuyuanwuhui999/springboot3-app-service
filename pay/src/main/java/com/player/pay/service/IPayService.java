package com.player.pay.service;

import com.player.common.entity.ResultEntity;

/**
 * 会员服务（pay）接口
 */
public interface IPayService {

    /** 会员套餐列表（上架的，按 sort 升序） */
    ResultEntity getVipPackageList();

    /** 当前用户最近一次会员情况（套餐 / 到期时间 / 是否会员 / 是否已过期） */
    ResultEntity getUserVipInfo(String userId);

    /** 创建会员订单（待支付） */
    ResultEntity createVipOrder(String userId, int packageId);

    /** 支付会员订单（mock 支付）并开通/续费会员 */
    ResultEntity payVipOrder(String userId, String orderNo);
}
