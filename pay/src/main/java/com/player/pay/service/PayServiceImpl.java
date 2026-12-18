package com.player.pay.service;

import com.alibaba.fastjson2.JSON;
import com.player.common.entity.ResultEntity;
import com.player.common.entity.ResultUtil;
import com.player.pay.entity.UserVipEntity;
import com.player.pay.entity.VipOrderEntity;
import com.player.pay.entity.VipPackageEntity;
import com.player.pay.mapper.PayMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会员服务实现：套餐列表、用户会员情况、下单、支付（mock）、开通/续费。
 * <p>
 * 会员（user_vip / vip_order / vip_package）音乐、电影等业务共用。
 */
@Service
public class PayServiceImpl implements IPayService {

    private static final Logger log = LoggerFactory.getLogger(PayServiceImpl.class);

    @Autowired
    private PayMapper payMapper;

    /**
     * 查询会员套餐列表（vip_package，只返回上架 status=1 的，按 sort 升序、id 升序）。
     * benefit 在库里是 JSON 数组字符串，这里解析成数组返回，方便前端直接渲染。
     */
    @Override
    public ResultEntity getVipPackageList() {
        List<VipPackageEntity> packages = payMapper.getVipPackageList();
        List<Map<String, Object>> data = new ArrayList<>();
        for (VipPackageEntity p : packages) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", p.getId());
            item.put("name", p.getName());
            item.put("packageType", p.getPackageType());
            item.put("price", p.getPrice());
            item.put("originalPrice", p.getOriginalPrice());
            item.put("durationDays", p.getDurationDays());
            item.put("description", p.getDescription());
            Object benefit = p.getBenefit();
            if (benefit != null && !String.valueOf(benefit).trim().isEmpty()) {
                try {
                    benefit = JSON.parseArray(String.valueOf(benefit));
                } catch (Exception e) {
                    log.warn("套餐 benefit 不是合法 JSON 数组，原样返回: {}", e.getMessage());
                }
            } else {
                benefit = null;
            }
            item.put("benefit", benefit);
            item.put("isRecommend", p.getIsRecommend());
            item.put("sort", p.getSort());
            item.put("status", p.getStatus());
            data.add(item);
        }
        ResultEntity resultEntity = ResultUtil.success(data);
        resultEntity.setTotal((long) data.size());
        return resultEntity;
    }

    /** 下单/支付返回体：订单快照 + 当前会员状态（字段与 FastAPI 端保持一致） */
    private Map<String, Object> buildVipOrderPayload(VipOrderEntity order) {
        UserVipEntity vip = payMapper.getUserVip(order.getUserId());
        boolean isForever = vip != null && Integer.valueOf(1).equals(vip.getIsForever());
        Date expireTime = vip == null ? null : vip.getExpireTime();
        boolean isVip = isForever || (expireTime != null && expireTime.after(new Date()));
        boolean isExpired = !isVip && expireTime != null;
        String packageName = null;
        if (vip != null && vip.getLastPackageId() != null) {
            try {
                packageName = payMapper.getVipPackageName(vip.getLastPackageId());
            } catch (Exception e) {
                log.warn("查询套餐名称失败: {}", e.getMessage());
            }
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderNo", order.getOrderNo());
        data.put("payStatus", order.getPayStatus());
        data.put("payType", order.getPayType());
        data.put("payTime", order.getPayTime());
        data.put("price", order.getPrice());
        data.put("packageId", order.getPackageId());
        data.put("packageName", order.getPackageName());
        data.put("durationDays", order.getDurationDays());
        data.put("vipStartTime", order.getVipStartTime());
        data.put("vipExpireTime", order.getVipExpireTime());
        data.put("isVip", isVip);
        data.put("isExpired", isExpired);
        data.put("isForever", isForever ? 1 : 0);
        data.put("vipLevel", vip == null ? null : vip.getVipLevel());
        data.put("startTime", vip == null ? null : vip.getStartTime());
        data.put("expireTime", expireTime);
        data.put("lastOrderNo", vip == null ? null : vip.getLastOrderNo());
        return data;
    }

    /**
     * 创建会员订单（待支付）。
     * 只允许购买上架（status=1）的套餐；订单里存套餐名/价格/天数快照；本接口不改会员状态。
     */
    @Override
    public ResultEntity createVipOrder(String userId, int packageId) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        if (packageId <= 0) {
            return ResultUtil.fail(null, "套餐ID不能为空");
        }
        VipPackageEntity pkg = payMapper.getVipPackageById(packageId);
        if (pkg == null || !Integer.valueOf(1).equals(pkg.getStatus())) {
            return ResultUtil.fail(null, "套餐不存在或已下架");
        }

        Date now = new Date();
        String orderNo = "VIP" + new java.text.SimpleDateFormat("yyyyMMddHHmmss").format(now)
                + String.format("%04d", new java.util.Random().nextInt(10000));
        VipOrderEntity order = new VipOrderEntity();
        order.setOrderNo(orderNo);
        order.setUserId(userId);
        order.setPackageId(pkg.getId());
        order.setPackageName(pkg.getName());
        order.setPrice(pkg.getPrice());
        order.setDurationDays(pkg.getDurationDays() == null ? 0 : pkg.getDurationDays());
        order.setPayStatus(0);
        payMapper.insertVipOrder(order);

        VipOrderEntity saved = payMapper.getVipOrderByNo(orderNo);
        return ResultUtil.success(buildVipOrderPayload(saved == null ? order : saved));
    }

    /**
     * 支付会员订单（mock 支付，直接成功）并开通/续费会员。
     * <p>
     * 到期时间（续费叠加）：
     * base = max(now, 当前 expire_time)；new_expire = base + 套餐 duration_days
     * <ul>
     *   <li>还没过期：在原到期时间上继续加（剩 10 天 + 月度 30 天 = 剩 40 天）</li>
     *   <li>已过期 / 首次购买：从现在开始算</li>
     *   <li>永久会员 / 永久套餐：保持永久，不叠加</li>
     * </ul>
     * 重复调用幂等（订单已支付时直接返回当前状态，不会重复叠加）；本项目不支持退款。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ResultEntity payVipOrder(String userId, String orderNo) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        if (orderNo == null || orderNo.trim().isEmpty()) {
            return ResultUtil.fail(null, "订单号不能为空");
        }

        VipOrderEntity order = payMapper.getVipOrderByNo(orderNo.trim());
        if (order == null || !userId.equals(order.getUserId())) {
            return ResultUtil.fail(null, "订单不存在");
        }
        if (Integer.valueOf(1).equals(order.getPayStatus())) {
            return ResultUtil.success(buildVipOrderPayload(order), "订单已支付，无需重复支付");
        }
        if (!Integer.valueOf(0).equals(order.getPayStatus())) {
            return ResultUtil.fail(null, "订单状态不可支付");
        }

        try {
            Date now = new Date();
            VipPackageEntity pkg = payMapper.getVipPackageById(order.getPackageId());
            boolean isForeverPkg = pkg != null && "forever".equals(pkg.getPackageType());

            // 锁住用户的会员行，避免并发支付重复叠加天数
            UserVipEntity vip = payMapper.lockUserVip(userId);
            boolean curIsForever = vip != null && Integer.valueOf(1).equals(vip.getIsForever());
            Date curExpire = vip == null ? null : vip.getExpireTime();
            Date curStart = vip == null ? null : vip.getStartTime();

            int isForever;
            Date base;
            Date expireTime;
            Date vipStart = curStart == null ? now : curStart;
            if (isForeverPkg || curIsForever) {
                isForever = 1;
                expireTime = (curIsForever && curExpire != null)
                        ? curExpire
                        : new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse("9999-12-31 23:59:59");
                base = vipStart;
            } else {
                isForever = 0;
                base = (curExpire != null && curExpire.after(now)) ? curExpire : now;
                long addMillis = (long) (order.getDurationDays() == null ? 0 : order.getDurationDays()) * 24L * 3600L * 1000L;
                expireTime = new Date(base.getTime() + addMillis);
            }

            // 幂等：只有「待支付 -> 已支付」成功的那一次才继续叠加
            String transactionId = "MOCK" + new java.text.SimpleDateFormat("yyyyMMddHHmmssSSS").format(now);
            int affected = payMapper.markVipOrderPaid(order.getOrderNo(), "mock", transactionId);
            if (affected != 1) {
                VipOrderEntity fresh = payMapper.getVipOrderByNo(order.getOrderNo());
                return ResultUtil.success(buildVipOrderPayload(fresh == null ? order : fresh), "订单已支付，无需重复支付");
            }

            UserVipEntity save = new UserVipEntity();
            save.setUserId(userId);
            save.setVipLevel(1);
            save.setStartTime(vipStart);
            save.setExpireTime(expireTime);
            save.setIsForever(isForever);
            save.setLastPackageId(order.getPackageId());
            save.setLastOrderNo(order.getOrderNo());
            if (vip == null) {
                payMapper.insertUserVip(save);
            } else {
                payMapper.updateUserVip(save);
            }
            payMapper.updateVipOrderTimes(order.getOrderNo(), base, expireTime);

            VipOrderEntity fresh = payMapper.getVipOrderByNo(order.getOrderNo());
            return ResultUtil.success(buildVipOrderPayload(fresh == null ? order : fresh), "支付成功，会员已开通");
        } catch (Exception e) {
            log.error("支付会员订单失败: {}", e.getMessage(), e);
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return ResultUtil.fail(null, "支付会员订单失败: " + e.getMessage());
        }
    }

    /**
     * 查询当前用户最近一次会员情况（套餐 / 到期时间 / 是否会员 / 是否已过期）。
     * <p>
     * 前端「是否会员、是否已过期、会员过期时间、过期多少天」都用这个接口；
     * 过期多少天由前端按 expireTime 计算，服务端不返回天数。
     * 没有会员记录时返回 isVip=false, isExpired=false，其余字段为 null。
     */
    @Override
    public ResultEntity getUserVipInfo(String userId) {
        UserVipEntity vip = (userId == null || userId.trim().isEmpty())
                ? null : payMapper.getUserVip(userId);

        Map<String, Object> info = new LinkedHashMap<>();
        if (vip == null) {
            info.put("isVip", false);
            info.put("isExpired", false);
            info.put("isForever", 0);
            info.put("vipLevel", null);
            info.put("startTime", null);
            info.put("expireTime", null);
            info.put("packageId", null);
            info.put("packageName", null);
            info.put("lastOrderNo", null);
            return ResultUtil.success(info);
        }

        boolean isForever = Integer.valueOf(1).equals(vip.getIsForever());
        Date expireTime = vip.getExpireTime();
        boolean isVip = isForever || (expireTime != null && expireTime.after(new Date()));
        boolean isExpired = !isVip && expireTime != null;

        String packageName = null;
        if (vip.getLastPackageId() != null) {
            try {
                packageName = payMapper.getVipPackageName(vip.getLastPackageId());
            } catch (Exception e) {
                log.warn("查询套餐名称失败: {}", e.getMessage());
            }
        }

        info.put("isVip", isVip);
        info.put("isExpired", isExpired);
        info.put("isForever", isForever ? 1 : 0);
        info.put("vipLevel", vip.getVipLevel());
        info.put("startTime", vip.getStartTime());
        info.put("expireTime", expireTime);
        info.put("packageId", vip.getLastPackageId());
        info.put("packageName", packageName);
        info.put("lastOrderNo", vip.getLastOrderNo());
        return ResultUtil.success(info);
    }

}
