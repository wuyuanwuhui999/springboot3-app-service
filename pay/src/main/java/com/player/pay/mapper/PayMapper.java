package com.player.pay.mapper;

import com.player.pay.entity.MusicOrderEntity;
import com.player.pay.entity.MusicSaleInfoEntity;
import com.player.pay.entity.UserMusicPurchaseEntity;
import com.player.pay.entity.UserVipEntity;
import com.player.pay.entity.VipOrderEntity;
import com.player.pay.entity.VipPackageEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/**
 * 会员服务（pay）Mapper：套餐 / 订单 / 用户会员
 * 表：vip_package、vip_order、user_vip（音乐、电影共用）
 */
@Mapper
public interface PayMapper {

    /** 会员套餐列表（vip_package，按 sort 升序、id 升序） */
    List<VipPackageEntity> getVipPackageList();

    /** 按套餐 id 取套餐名称（user_vip.last_package_id 展示用） */
    String getVipPackageName(@Param("packageId") Integer packageId);

    /** 按 id 取套餐（含下架的；下单/支付时用） */
    VipPackageEntity getVipPackageById(@Param("packageId") Integer packageId);

    /** 新增会员订单（待支付） */
    int insertVipOrder(VipOrderEntity order);

    /** 按订单号查订单 */
    VipOrderEntity getVipOrderByNo(@Param("orderNo") String orderNo);

    /** 当前用户最近的待支付会员订单（pay_status=0） */
    VipOrderEntity getPendingVipOrder(@Param("userId") String userId);

    /** 取消待支付会员订单（pay_status 0 -> 2，只改自己的待支付订单；返回受影响行数） */
    int cancelVipOrder(@Param("orderNo") String orderNo, @Param("userId") String userId);

    /** 订单 待支付 -> 已支付（幂等：只更新 pay_status=0 的行，返回受影响行数） */
    int markVipOrderPaid(@Param("orderNo") String orderNo,
                         @Param("payType") String payType,
                         @Param("transactionId") String transactionId);

    /** 回填订单的 vip_start_time / vip_expire_time */
    int updateVipOrderTimes(@Param("orderNo") String orderNo,
                            @Param("vipStartTime") Date vipStartTime,
                            @Param("vipExpireTime") Date vipExpireTime);

    /** 查用户的会员记录（user_vip，一人一条；没有记录返回 null） */
    UserVipEntity getUserVip(@Param("userId") String userId);

    /** 锁住用户的会员行（SELECT ... FOR UPDATE），避免并发支付重复叠加 */
    UserVipEntity lockUserVip(@Param("userId") String userId);

    /** 新增用户会员记录 */
    int insertUserVip(UserVipEntity vip);

    /** 更新用户会员记录（到期时间 / 最近套餐 / 最近订单） */
    int updateUserVip(UserVipEntity vip);

    // ==================== 单曲购买（music_order 订单 + user_music_purchase 权益） ====================

    /** 歌曲售卖信息（只读 music 表：歌名 / 歌手 / 封面 / need_vip / price） */
    MusicSaleInfoEntity getMusicSaleInfo(@Param("musicId") Integer musicId);

    /** 新增单曲订单（待支付） */
    int insertMusicOrder(MusicOrderEntity order);

    /** 按订单号查单曲订单 */
    MusicOrderEntity getMusicOrderByNo(@Param("orderNo") String orderNo);

    /** 查同一用户同一首歌的待支付订单（有则不允许再下单） */
    MusicOrderEntity getPendingMusicOrder(@Param("userId") String userId, @Param("musicId") Integer musicId);

    /** 锁住订单行（SELECT ... FOR UPDATE），避免并发支付重复写权益 */
    MusicOrderEntity lockMusicOrder(@Param("orderNo") String orderNo);

    /** 单曲订单 待支付 -> 已支付（幂等：只更新 pay_status=0 的行，返回受影响行数） */
    int markMusicOrderPaid(@Param("orderNo") String orderNo,
                           @Param("payType") String payType,
                           @Param("transactionId") String transactionId);

    /** 取消待支付单曲订单（待支付 -> 已取消 2，返回受影响行数） */
    int cancelMusicOrder(@Param("orderNo") String orderNo, @Param("userId") String userId);

    /** 我的单曲订单列表（payStatus 可空 = 查全部，按下单时间倒序分页） */
    List<MusicOrderEntity> listMusicOrders(@Param("userId") String userId,
                                           @Param("payStatus") Integer payStatus,
                                           @Param("offset") int offset,
                                           @Param("pageSize") int pageSize);

    /** 我的单曲订单总数（payStatus 可空） */
    int countMusicOrders(@Param("userId") String userId, @Param("payStatus") Integer payStatus);

    /** 写入已购权益（INSERT IGNORE：唯一键 (user_id, music_id) 兜底幂等） */
    int insertMusicPurchase(@Param("userId") String userId,
                            @Param("musicId") Integer musicId,
                            @Param("orderNo") String orderNo,
                            @Param("price") BigDecimal price);

    /** 查用户是否已购某首单曲（没买返回 null） */
    UserMusicPurchaseEntity getMusicPurchase(@Param("userId") String userId, @Param("musicId") Integer musicId);

    /** 我的已购单曲列表（JOIN music / music_order 带出歌曲信息，按购买时间倒序分页） */
    List<UserMusicPurchaseEntity> listMusicPurchases(@Param("userId") String userId,
                                                     @Param("offset") int offset,
                                                     @Param("pageSize") int pageSize);

    /** 已购单曲总数 */
    int countMusicPurchases(@Param("userId") String userId);

    /** 批量查已购的歌曲 id（订单列表里标记 isPurchased 用） */
    List<Integer> selectPurchasedMusicIds(@Param("userId") String userId, @Param("musicIds") List<Integer> musicIds);
}
