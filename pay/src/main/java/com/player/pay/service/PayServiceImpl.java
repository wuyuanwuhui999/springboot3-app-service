package com.player.pay.service;

import com.alibaba.fastjson2.JSON;
import com.player.common.entity.ResultEntity;
import com.player.common.entity.ResultUtil;
import com.player.pay.entity.MusicOrderEntity;
import com.player.pay.entity.MusicSaleInfoEntity;
import com.player.pay.entity.UserMusicPurchaseEntity;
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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    /** 会员订单快照返回体（getPendingVipOrder / cancelVipOrder 用，不含 user_vip 状态） */
    private Map<String, Object> buildVipOrderSimplePayload(VipOrderEntity order) {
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
        data.put("createTime", order.getCreateTime());
        return data;
    }

    /** 待支付会员订单返回体（getPendingVipOrder 的 data）；没有待支付订单时 hasPendingOrder=false、其余为 null */
    private Map<String, Object> buildPendingVipOrderPayload(VipOrderEntity pending) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("hasPendingOrder", pending != null);
        if (pending == null) {
            data.put("orderNo", null);
            data.put("payStatus", null);
            data.put("payType", null);
            data.put("payTime", null);
            data.put("price", null);
            data.put("packageId", null);
            data.put("packageName", null);
            data.put("durationDays", null);
            data.put("vipStartTime", null);
            data.put("vipExpireTime", null);
            data.put("createTime", null);
            return data;
        }
        data.putAll(buildVipOrderSimplePayload(pending));
        return data;
    }

    @Override
    public ResultEntity getPendingVipOrder(String userId) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        try {
            VipOrderEntity pending = payMapper.getPendingVipOrder(userId);
            return ResultUtil.success(buildPendingVipOrderPayload(pending));
        } catch (Exception e) {
            log.error("查询待支付会员订单失败: {}", e.getMessage(), e);
            return ResultUtil.fail(null, "查询待支付会员订单失败: " + e.getMessage());
        }
    }

    /**
     * 取消待支付的会员订单（pay_status 0 -> 2）。
     * 只能取消自己的待支付订单；已支付不能取消；已取消幂等返回；不支持退款。
     */
    @Override
    public ResultEntity cancelVipOrder(String userId, String orderNo) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        if (orderNo == null || orderNo.trim().isEmpty()) {
            return ResultUtil.fail(null, "订单号不能为空");
        }
        String no = orderNo.trim();
        VipOrderEntity order = payMapper.getVipOrderByNo(no);
        if (order == null || !userId.equals(order.getUserId())) {
            return ResultUtil.fail(null, "订单不存在");
        }
        int payStatus = order.getPayStatus() == null ? 0 : order.getPayStatus();
        if (payStatus == 1) {
            return ResultUtil.fail(null, "订单已支付，无法取消");
        }
        if (payStatus == 2) {
            return ResultUtil.success(buildVipOrderSimplePayload(order), "订单已取消");
        }
        if (payStatus != 0) {
            return ResultUtil.fail(null, "订单状态不可取消");
        }
        try {
            int affected = payMapper.cancelVipOrder(no, userId);
            VipOrderEntity fresh = payMapper.getVipOrderByNo(no);
            if (affected != 1) {
                if (fresh != null && fresh.getPayStatus() != null && fresh.getPayStatus() == 2) {
                    return ResultUtil.success(buildVipOrderSimplePayload(fresh), "订单已取消");
                }
                return ResultUtil.fail(null, "订单已支付，无法取消");
            }
            return ResultUtil.success(buildVipOrderSimplePayload(fresh == null ? order : fresh), "订单已取消");
        } catch (Exception e) {
            log.error("取消会员订单失败: orderNo={}", no, e);
            return ResultUtil.fail(null, "取消会员订单失败: " + e.getMessage());
        }
    }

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

    // ==================== 单曲购买（music_order 订单 + user_music_purchase 权益，永久有效） ====================

    /** 单曲订单返回体（与 FastAPI 端字段一致；isPurchased 为 null 时不输出该字段） */
    /** 待支付单曲订单返回体（getPendingMusicOrder 的 data；createMusicOrder 被待支付订单拦截时也用它） */
    private Map<String, Object> buildPendingMusicOrderPayload(MusicOrderEntity pending, int musicId) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (pending == null) {
            data.put("hasPendingOrder", false);
            data.put("orderNo", null);
            data.put("payStatus", null);
            data.put("payType", null);
            data.put("payTime", null);
            data.put("price", null);
            data.put("musicId", musicId);
            data.put("songName", null);
            data.put("authorName", null);
            data.put("cover", null);
            data.put("createTime", null);
            data.put("isPurchased", false);
            return data;
        }
        Map<String, Object> order = buildMusicOrderPayload(pending, false);
        data.put("hasPendingOrder", true);
        data.putAll(order);
        return data;
    }

    @Override
    public ResultEntity getPendingMusicOrder(String userId, int musicId) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        if (musicId <= 0) {
            return ResultUtil.fail(null, "歌曲ID不能为空");
        }
        try {
            MusicOrderEntity pending = payMapper.getPendingMusicOrder(userId, musicId);
            return ResultUtil.success(buildPendingMusicOrderPayload(pending, musicId));
        } catch (Exception e) {
            log.error("查询待支付单曲订单失败: musicId={}", musicId, e);
            return ResultUtil.fail(null, "查询待支付单曲订单失败: " + e.getMessage());
        }
    }

    private Map<String, Object> buildMusicOrderPayload(MusicOrderEntity order, Boolean isPurchased) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderNo", order.getOrderNo());
        data.put("payStatus", order.getPayStatus());
        data.put("payType", order.getPayType());
        data.put("payTime", order.getPayTime());
        data.put("price", order.getPrice());
        data.put("musicId", order.getMusicId());
        data.put("songName", order.getSongName());
        data.put("authorName", order.getAuthorName());
        data.put("cover", order.getCover());
        data.put("createTime", order.getCreateTime());
        if (isPurchased != null) {
            data.put("isPurchased", isPurchased);
        }
        return data;
    }

    /** 当前用户是否为有效会员（is_forever=1 或 expire_time > now） */
    private boolean isVipUser(String userId) {
        if (userId == null || userId.trim().isEmpty()) {
            return false;
        }
        try {
            UserVipEntity vip = payMapper.getUserVip(userId);
            if (vip == null) {
                return false;
            }
            boolean isForever = Integer.valueOf(1).equals(vip.getIsForever());
            Date expire = vip.getExpireTime();
            return isForever || (expire != null && expire.after(new Date()));
        } catch (Exception e) {
            log.warn("会员状态查询失败，按非会员处理: {}", e.getMessage());
            return false;
        }
    }

    /** 单曲订单号：MO + yyyyMMddHHmmss + 4 位随机数 */
    private String genMusicOrderNo(Date now) {
        return "MO" + new java.text.SimpleDateFormat("yyyyMMddHHmmss").format(now)
                + String.format("%04d", new java.util.Random().nextInt(10000));
    }

    /**
     * 查询单曲售卖信息（购买弹窗 / agent 确认话术用，不依赖用户身份）。
     * canBuy = needVip=1 且 price>0（只有会员专享且设了价的歌才允许单曲购买）。
     */
    @Override
    public ResultEntity getMusicSaleInfo(int musicId) {
        if (musicId <= 0) {
            return ResultUtil.fail(null, "歌曲ID不能为空");
        }
        MusicSaleInfoEntity music = payMapper.getMusicSaleInfo(musicId);
        if (music == null) {
            return ResultUtil.fail(null, "歌曲不存在");
        }
        int needVip = Integer.valueOf(1).equals(music.getNeedVip()) ? 1 : 0;
        BigDecimal price = music.getPrice() == null ? BigDecimal.ZERO : music.getPrice();
        boolean canBuy = needVip == 1 && price.compareTo(BigDecimal.ZERO) > 0;

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("musicId", music.getId());
        data.put("songName", music.getSongName());
        data.put("authorName", music.getAuthorName());
        data.put("cover", music.getCover());
        data.put("needVip", needVip);
        data.put("price", price);
        data.put("canBuy", canBuy);
        return ResultUtil.success(data);
    }

    /**
     * 创建单曲订单（待支付）。规则（与 FastAPI 端一致）：
     * 1) 歌曲必须存在；只有 needVip=1 且 price>0 的歌可以买；
     * 2) 有效会员不能下单（「您已是会员，可直接播放完整版，无需购买」）；
     * 3) 已购不能再买（「您已购买过该单曲，无需重复购买」）；
     * 4) 同一首歌已有待支付订单时拦截（「您有未支付订单（订单号）…」）；
     * 价格/歌名/歌手/封面来自 DB（music 表），下单时做快照；本接口只下单，支付走 payMusicOrder。
     */
    @Override
    public ResultEntity createMusicOrder(String userId, int musicId) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        if (musicId <= 0) {
            return ResultUtil.fail(null, "歌曲ID不能为空");
        }
        MusicSaleInfoEntity music = payMapper.getMusicSaleInfo(musicId);
        if (music == null) {
            return ResultUtil.fail(null, "歌曲不存在");
        }
        if (!Integer.valueOf(1).equals(music.getNeedVip())) {
            return ResultUtil.fail(null, "该歌曲为免费歌曲，无需购买");
        }
        BigDecimal price = music.getPrice();
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
            return ResultUtil.fail(null, "该歌曲暂不支持单曲购买");
        }
        if (isVipUser(userId)) {
            return ResultUtil.fail(null, "您已是会员，可直接播放完整版，无需购买");
        }
        if (payMapper.getMusicPurchase(userId, musicId) != null) {
            return ResultUtil.fail(null, "您已购买过该单曲，无需重复购买");
        }
        MusicOrderEntity pending = payMapper.getPendingMusicOrder(userId, musicId);
        if (pending != null) {
            // 有待支付订单就不能再下单：返回待支付订单信息（orderNo 等），前端可直接引导去支付 / 取消
            return ResultUtil.fail(buildPendingMusicOrderPayload(pending, musicId),
                    "您有未支付订单（" + pending.getOrderNo() + "），请先支付或取消后再下单");
        }

        try {
            Date now = new Date();
            MusicOrderEntity order = new MusicOrderEntity();
            order.setOrderNo(genMusicOrderNo(now));
            order.setUserId(userId);
            order.setMusicId(musicId);
            order.setSongName(music.getSongName());
            order.setAuthorName(music.getAuthorName());
            order.setCover(music.getCover());
            order.setPrice(price);
            order.setPayStatus(0);
            payMapper.insertMusicOrder(order);

            MusicOrderEntity saved = payMapper.getMusicOrderByNo(order.getOrderNo());
            return ResultUtil.success(buildMusicOrderPayload(saved == null ? order : saved, false));
        } catch (Exception e) {
            log.error("创建单曲订单失败: {}", e.getMessage(), e);
            return ResultUtil.fail(null, "创建单曲订单失败: " + e.getMessage());
        }
    }

    /**
     * 支付单曲订单（mock 支付）并写入已购权益（永久有效）。
     * 事务内：FOR UPDATE 锁订单行 -> 待支付改已支付（受影响行数=1 才继续）-> INSERT IGNORE 写 user_music_purchase。
     * 订单已支付时幂等返回；不支持退款。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ResultEntity payMusicOrder(String userId, String orderNo) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        if (orderNo == null || orderNo.trim().isEmpty()) {
            return ResultUtil.fail(null, "订单号不能为空");
        }
        MusicOrderEntity order = payMapper.getMusicOrderByNo(orderNo.trim());
        if (order == null || !userId.equals(order.getUserId())) {
            return ResultUtil.fail(null, "订单不存在");
        }
        if (Integer.valueOf(1).equals(order.getPayStatus())) {
            return ResultUtil.success(buildMusicOrderPayload(order, true), "订单已支付，无需重复支付");
        }
        if (!Integer.valueOf(0).equals(order.getPayStatus())) {
            return ResultUtil.fail(null, "订单状态不可支付");
        }

        try {
            Date now = new Date();
            MusicOrderEntity locked = payMapper.lockMusicOrder(order.getOrderNo());
            if (locked == null || !userId.equals(locked.getUserId())) {
                return ResultUtil.fail(null, "订单不存在");
            }
            String transactionId = "MOCK" + new java.text.SimpleDateFormat("yyyyMMddHHmmssSSS").format(now);
            int affected = payMapper.markMusicOrderPaid(order.getOrderNo(), "mock", transactionId);
            if (affected != 1) {
                MusicOrderEntity fresh = payMapper.getMusicOrderByNo(order.getOrderNo());
                return ResultUtil.success(buildMusicOrderPayload(fresh == null ? order : fresh, true),
                        "订单已支付，无需重复支付");
            }
            payMapper.insertMusicPurchase(userId, locked.getMusicId(), order.getOrderNo(), locked.getPrice());

            MusicOrderEntity fresh = payMapper.getMusicOrderByNo(order.getOrderNo());
            return ResultUtil.success(buildMusicOrderPayload(fresh == null ? order : fresh, true),
                    "支付成功，单曲已购买（永久有效）");
        } catch (Exception e) {
            log.error("支付单曲订单失败: {}", e.getMessage(), e);
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return ResultUtil.fail(null, "支付单曲订单失败: " + e.getMessage());
        }
    }

    /** 取消待支付的单曲订单（已支付不能取消；已取消幂等返回） */
    @Override
    public ResultEntity cancelMusicOrder(String userId, String orderNo) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        if (orderNo == null || orderNo.trim().isEmpty()) {
            return ResultUtil.fail(null, "订单号不能为空");
        }
        MusicOrderEntity order = payMapper.getMusicOrderByNo(orderNo.trim());
        if (order == null || !userId.equals(order.getUserId())) {
            return ResultUtil.fail(null, "订单不存在");
        }
        if (Integer.valueOf(1).equals(order.getPayStatus())) {
            return ResultUtil.fail(null, "订单已支付，无法取消");
        }
        if (Integer.valueOf(2).equals(order.getPayStatus())) {
            return ResultUtil.success(buildMusicOrderPayload(order, false), "订单已取消");
        }
        if (!Integer.valueOf(0).equals(order.getPayStatus())) {
            return ResultUtil.fail(null, "订单状态不可取消");
        }

        try {
            payMapper.cancelMusicOrder(order.getOrderNo(), userId);
            MusicOrderEntity fresh = payMapper.getMusicOrderByNo(order.getOrderNo());
            return ResultUtil.success(buildMusicOrderPayload(fresh == null ? order : fresh, false), "订单已取消");
        } catch (Exception e) {
            log.error("取消单曲订单失败: {}", e.getMessage(), e);
            return ResultUtil.fail(null, "取消单曲订单失败: " + e.getMessage());
        }
    }

    /** 我的单曲订单列表（含待支付 / 已支付 / 已取消），按下单时间倒序分页；payStatus 可选过滤 */
    @Override
    public ResultEntity getMusicOrderList(String userId, Integer payStatus, int pageNum, int pageSize) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        int page = pageNum < 1 ? 1 : pageNum;
        int size = pageSize < 1 ? 20 : Math.min(pageSize, 500);
        int offset = (page - 1) * size;

        int total = payMapper.countMusicOrders(userId, payStatus);
        List<MusicOrderEntity> orders = total == 0
                ? new ArrayList<>() : payMapper.listMusicOrders(userId, payStatus, offset, size);

        Set<Integer> purchasedIds = new HashSet<>();
        if (!orders.isEmpty()) {
            List<Integer> ids = new ArrayList<>();
            for (MusicOrderEntity o : orders) {
                if (o.getMusicId() != null) {
                    ids.add(o.getMusicId());
                }
            }
            if (!ids.isEmpty()) {
                List<Integer> purchased = payMapper.selectPurchasedMusicIds(userId, ids);
                if (purchased != null) {
                    purchasedIds.addAll(purchased);
                }
            }
        }

        List<Map<String, Object>> data = new ArrayList<>();
        for (MusicOrderEntity o : orders) {
            data.add(buildMusicOrderPayload(o, purchasedIds.contains(o.getMusicId())));
        }
        ResultEntity resultEntity = ResultUtil.success(data);
        resultEntity.setTotal((long) total);
        return resultEntity;
    }

    /** 我已购的单曲列表（按购买时间倒序分页，永久有效） */
    @Override
    public ResultEntity getMusicPurchaseList(String userId, int pageNum, int pageSize) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        int page = pageNum < 1 ? 1 : pageNum;
        int size = pageSize < 1 ? 20 : Math.min(pageSize, 500);
        int offset = (page - 1) * size;

        int total = payMapper.countMusicPurchases(userId);
        List<UserMusicPurchaseEntity> rows = total == 0
                ? new ArrayList<>() : payMapper.listMusicPurchases(userId, offset, size);
        List<Map<String, Object>> data = new ArrayList<>();
        for (UserMusicPurchaseEntity p : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("musicId", p.getMusicId());
            item.put("songName", p.getSongName());
            item.put("authorName", p.getAuthorName());
            item.put("cover", p.getCover());
            item.put("price", p.getPrice());
            item.put("orderNo", p.getOrderNo());
            item.put("payTime", p.getPayTime() != null ? p.getPayTime() : p.getCreateTime());
            data.add(item);
        }
        ResultEntity resultEntity = ResultUtil.success(data);
        resultEntity.setTotal((long) total);
        return resultEntity;
    }

    /** 单曲是否已购买：{musicId, isPurchased, orderNo, payTime} */
    @Override
    public ResultEntity isMusicPurchased(String userId, int musicId) {
        if (userId == null || userId.trim().isEmpty()) {
            return ResultUtil.fail(null, "用户ID不能为空");
        }
        if (musicId <= 0) {
            return ResultUtil.fail(null, "歌曲ID不能为空");
        }
        UserMusicPurchaseEntity row = payMapper.getMusicPurchase(userId, musicId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("musicId", musicId);
        data.put("isPurchased", row != null);
        data.put("orderNo", row == null ? null : row.getOrderNo());
        data.put("payTime", row == null ? null : row.getCreateTime());
        return ResultUtil.success(data);
    }
}
