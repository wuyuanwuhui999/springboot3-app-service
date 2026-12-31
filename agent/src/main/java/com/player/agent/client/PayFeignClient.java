package com.player.agent.client;

import com.player.common.entity.ResultEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * pay 会员服务 Feign 客户端（Nacos 服务名 pay-service）。
 *
 * <p>agent 的会员/单曲购买工具（queryVipPackages / getUserVipInfo / createVipOrder / payVipOrder /
 * getMusicSaleInfo / createMusicOrder / payMusicOrder / isMusicPurchased）都走这里，
 * 复用 pay 模块的套餐/订单/续费/单曲规则，不在 agent 里重复实现（与 FastAPI 侧复用 PayService 对齐）。
 */
@FeignClient(name = "pay-service")
public interface PayFeignClient {

    /** 上架会员套餐列表 */
    @GetMapping("/service/pay/getVipPackageList")
    ResultEntity getVipPackageList();

    /** 当前用户会员情况（X-User-Id 由网关/调用方透传） */
    @GetMapping("/service/pay/getUserVipInfo")
    ResultEntity getUserVipInfo(@RequestHeader("X-User-Id") String userId);

    /** 创建会员订单（待支付） */
    @PostMapping("/service/pay/createVipOrder")
    ResultEntity createVipOrder(@RequestHeader("X-User-Id") String userId,
                               @RequestParam("packageId") int packageId);

    /** 支付会员订单（mock 支付）并开通/续费 */
    @PostMapping("/service/pay/payVipOrder")
    ResultEntity payVipOrder(@RequestHeader("X-User-Id") String userId,
                             @RequestParam("orderNo") String orderNo);

    // ==================== 单曲购买（pay 模块 music_order + user_music_purchase，永久有效） ====================

    /** 单曲售卖信息（歌名/歌手/封面/needVip/price/canBuy） */
    @GetMapping("/service/pay/getMusicSaleInfo")
    ResultEntity getMusicSaleInfo(@RequestParam("musicId") int musicId);

    /** 创建单曲订单（待支付） */
    @PostMapping("/service/pay/createMusicOrder")
    ResultEntity createMusicOrder(@RequestHeader("X-User-Id") String userId,
                                  @RequestParam("musicId") int musicId);

    /** 支付单曲订单（mock 支付）并写入已购权益（永久有效） */
    @PostMapping("/service/pay/payMusicOrder")
    ResultEntity payMusicOrder(@RequestHeader("X-User-Id") String userId,
                               @RequestParam("orderNo") String orderNo);

    /** 单曲是否已购买 */
    @GetMapping("/service/pay/isMusicPurchased")
    ResultEntity isMusicPurchased(@RequestHeader("X-User-Id") String userId,
                                  @RequestParam("musicId") int musicId);
}
