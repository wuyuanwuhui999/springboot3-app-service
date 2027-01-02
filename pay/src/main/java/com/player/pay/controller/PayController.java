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
    @GetMapping("/pay/getPendingVipOrder")
    public ResultEntity getPendingVipOrder(
            @RequestHeader(value = "X-User-Id", required = false) String userId
    ) {
        return payService.getPendingVipOrder(userId);
    }

    @PostMapping("/pay/cancelVipOrder")
    public ResultEntity cancelVipOrder(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestParam("orderNo") String orderNo
    ) {
        return payService.cancelVipOrder(userId, orderNo);
    }

    @PostMapping("/pay/payVipOrder")
    public ResultEntity payVipOrder(
            @RequestParam(name = "orderNo", required = true) String orderNo,
            @RequestHeader("X-User-Id") String userId
    ) {
        return payService.payVipOrder(userId, orderNo);
    }

    // ==================== 单曲购买（music_order 订单 + user_music_purchase 权益，永久有效） ====================

    // 单曲售卖信息（购买弹窗 / agent 确认话术用，不依赖用户身份）
    @GetMapping("/pay/getMusicSaleInfo")
    public ResultEntity getMusicSaleInfo(
            @RequestParam(name = "musicId", required = true) int musicId
    ) {
        return payService.getMusicSaleInfo(musicId);
    }

    // 创建单曲订单（待支付）
    @PostMapping("/pay/createMusicOrder")
    public ResultEntity createMusicOrder(
            @RequestParam(name = "musicId", required = true) int musicId,
            @RequestHeader("X-User-Id") String userId
    ) {
        return payService.createMusicOrder(userId, musicId);
    }

    // 支付单曲订单（mock 支付）并写入已购权益（永久有效）
    @PostMapping("/pay/payMusicOrder")
    public ResultEntity payMusicOrder(
            @RequestParam(name = "orderNo", required = true) String orderNo,
            @RequestHeader("X-User-Id") String userId
    ) {
        return payService.payMusicOrder(userId, orderNo);
    }

    // 取消待支付的单曲订单
    @PostMapping("/pay/cancelMusicOrder")
    public ResultEntity cancelMusicOrder(
            @RequestParam(name = "orderNo", required = true) String orderNo,
            @RequestHeader("X-User-Id") String userId
    ) {
        return payService.cancelMusicOrder(userId, orderNo);
    }

    // 我的单曲订单列表（payStatus 可选：0=待支付 1=已支付 2=已取消）
    @GetMapping("/pay/getMusicOrderList")
    public ResultEntity getMusicOrderList(
            @RequestParam(name = "pageNum", required = false, defaultValue = "1") int pageNum,
            @RequestParam(name = "pageSize", required = false, defaultValue = "20") int pageSize,
            @RequestParam(name = "payStatus", required = false) Integer payStatus,
            @RequestHeader("X-User-Id") String userId
    ) {
        return payService.getMusicOrderList(userId, payStatus, pageNum, pageSize);
    }

    // 我已购的单曲列表（按购买时间倒序分页）
    @GetMapping("/pay/getMusicPurchaseList")
    public ResultEntity getMusicPurchaseList(
            @RequestParam(name = "pageNum", required = false, defaultValue = "1") int pageNum,
            @RequestParam(name = "pageSize", required = false, defaultValue = "20") int pageSize,
            @RequestHeader("X-User-Id") String userId
    ) {
        return payService.getMusicPurchaseList(userId, pageNum, pageSize);
    }

    // 单曲是否已购买（详情页 / 播放页判断用）
    @GetMapping("/pay/isMusicPurchased")
    public ResultEntity isMusicPurchased(
            @RequestParam(name = "musicId", required = true) int musicId,
            @RequestHeader("X-User-Id") String userId
    ) {
        return payService.isMusicPurchased(userId, musicId);
    }

    @GetMapping("/pay/getPendingMusicOrder")
    public ResultEntity getPendingMusicOrder(
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestParam("musicId") int musicId
    ) {
        return payService.getPendingMusicOrder(userId, musicId);
    }
}
