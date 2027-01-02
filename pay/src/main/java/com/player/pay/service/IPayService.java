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

    /** 查询当前用户的待支付会员订单（vip_order.pay_status=0，取最新一笔） */
    ResultEntity getPendingVipOrder(String userId);

    /** 取消待支付的会员订单（pay_status 0 -> 2） */
    ResultEntity cancelVipOrder(String userId, String orderNo);

    // ==================== 单曲购买（music_order 订单 + user_music_purchase 权益，永久有效） ====================

    /** 单曲售卖信息（歌名/歌手/封面/needVip/price/canBuy，不依赖用户身份） */
    ResultEntity getMusicSaleInfo(int musicId);

    /** 创建单曲订单（待支付） */
    ResultEntity createMusicOrder(String userId, int musicId);

    /** 支付单曲订单（mock 支付）并写入已购权益（永久有效） */
    ResultEntity payMusicOrder(String userId, String orderNo);

    /** 取消待支付的单曲订单 */
    ResultEntity cancelMusicOrder(String userId, String orderNo);

    /** 我的单曲订单列表（payStatus 可空 = 查全部） */
    ResultEntity getMusicOrderList(String userId, Integer payStatus, int pageNum, int pageSize);

    /** 我已购的单曲列表（按购买时间倒序分页） */
    ResultEntity getMusicPurchaseList(String userId, int pageNum, int pageSize);

    /** 单曲是否已购买 */
    ResultEntity isMusicPurchased(String userId, int musicId);

    /** 查询当前用户某首歌曲的待支付单曲订单（下单前判断 / 引导继续支付用） */
    ResultEntity getPendingMusicOrder(String userId, int musicId);
}
