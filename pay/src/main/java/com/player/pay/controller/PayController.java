package com.player.pay.controller;

import com.player.common.entity.ResultEntity;
import com.player.pay.service.IPayService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
 * 会员服务（pay）接口，统一前缀 /service/pay
 * <p>
 * 音乐、电影共用同一套会员（user_vip / vip_order / vip_package）。
 */
@RestController
@RequestMapping("/service")
public class PayController {

    @Autowired
    private IPayService payService;

    // 会员套餐列表
    @GetMapping("/pay/getVipPackageList")
    public ResultEntity getVipPackageList() {
        return payService.getVipPackageList();
    }

    // 当前用户最近一次会员情况
    @GetMapping("/pay/getUserVipInfo")
    public ResultEntity getUserVipInfo(
            @RequestHeader("X-User-Id") String userId
    ) {
        return payService.getUserVipInfo(userId);
    }

    // 创建会员订单（待支付）
    @PostMapping("/pay/createVipOrder")
    public ResultEntity createVipOrder(
            @RequestParam(name = "packageId", required = true) int packageId,
            @RequestHeader("X-User-Id") String userId
    ) {
        return payService.createVipOrder(userId, packageId);
    }

    // 支付会员订单（mock 支付，直接成功）并开通/续费会员
    @PostMapping("/pay/payVipOrder")
    public ResultEntity payVipOrder(
            @RequestParam(name = "orderNo", required = true) String orderNo,
            @RequestHeader("X-User-Id") String userId
    ) {
        return payService.payVipOrder(userId, orderNo);
    }
}
