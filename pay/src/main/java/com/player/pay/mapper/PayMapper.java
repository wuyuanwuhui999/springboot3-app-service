package com.player.pay.mapper;

import com.player.pay.entity.UserVipEntity;
import com.player.pay.entity.VipOrderEntity;
import com.player.pay.entity.VipPackageEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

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
}
