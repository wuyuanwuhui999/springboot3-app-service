package com.player.music.service.imp;

import com.alibaba.fastjson2.JSON;
import com.player.common.entity.ResultEntity;
import com.player.common.entity.ResultUtil;
import com.player.common.entity.UserEntity;
import com.player.music.entity.MusicEntity;
import com.player.music.entity.MusicFavoriteDirectoryEntity;
import com.player.music.entity.MusicFavoriteEntity;
import com.player.music.entity.MusicRecordEntity;
import com.player.music.entity.MusicSearchSqlEntity;
import com.player.music.mapper.MusicMapper;
import com.player.music.service.IMusicService;
import com.player.music.service.LlmSearchService;
import com.player.music.utils.MusicSmartSqlBuilder;
import com.player.music.utils.SqlConditionValidator;
import com.player.music.utils.VipMaskUtils;
import com.player.music.entity.MusicUserVipEntity;
import com.player.music.entity.MusicVipPackageEntity;
import com.player.music.entity.MusicVipOrderEntity;
import com.player.common.entity.ChatModelEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.util.ArrayList;
import java.util.Date;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.List;

@Slf4j
@Service
public class MusiceService implements IMusicService {

    @Autowired
    private MusicMapper musicMapper;

    /** 智能搜索用的大模型调用（NL2SQL） */
    @Autowired
    private LlmSearchService llmSearchService;

    /** 当前用户是否是有效会员（is_forever=1 或 expire_time > now()；无记录/过期/异常都算非会员） */
    private boolean isVip(String userId) {
        if (userId == null || userId.trim().isEmpty()) {
            return false;
        }
        try {
            MusicUserVipEntity vip = musicMapper.getMusicUserVip(userId);
            if (vip == null) {
                return false;
            }
            if (Integer.valueOf(1).equals(vip.getIsForever())) {
                return true;
            }
            return vip.getExpireTime() != null && vip.getExpireTime().after(new Date());
        } catch (Exception e) {
            // 查会员状态失败时按非会员处理：宁可多给试听，也不要把完整地址漏给非会员
            log.warn("查询用户会员状态失败，按非会员屏蔽播放地址: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 分类列表 / 搜索列表不返回播放地址（localPlayUrl、playUrl 置空 -> @JsonInclude(NON_NULL) 序列化时省略）。
     * 播放地址统一由 getMusicDetail（按歌曲 id + 会员身份）下发。
     */
    private List<MusicEntity> stripPlayUrls(List<MusicEntity> list) {
        if (list == null || list.isEmpty()) {
            return list;
        }
        for (MusicEntity m : list) {
            if (m != null) {
                m.setLocalPlayUrl(null);
            }
        }
        return list;
    }

    /**
     * 查询会员套餐列表（music_vip_package，只返回上架 status=1 的，按 sort 升序、id 升序）。
     * benefit 在库里是 JSON 数组字符串，这里解析成数组返回，方便前端直接渲染。
     */
    @Override
    public ResultEntity getVipPackageList() {
        List<MusicVipPackageEntity> packages = musicMapper.getVipPackageList();
        List<Map<String, Object>> data = new ArrayList<>();
        for (MusicVipPackageEntity p : packages) {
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
    private Map<String, Object> buildVipOrderPayload(MusicVipOrderEntity order) {
        MusicUserVipEntity vip = musicMapper.getMusicUserVip(order.getUserId());
        boolean isForever = vip != null && Integer.valueOf(1).equals(vip.getIsForever());
        Date expireTime = vip == null ? null : vip.getExpireTime();
        boolean isVip = isForever || (expireTime != null && expireTime.after(new Date()));
        boolean isExpired = !isVip && expireTime != null;
        String packageName = null;
        if (vip != null && vip.getLastPackageId() != null) {
            try {
                packageName = musicMapper.getVipPackageName(vip.getLastPackageId());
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
        MusicVipPackageEntity pkg = musicMapper.getVipPackageById(packageId);
        if (pkg == null || !Integer.valueOf(1).equals(pkg.getStatus())) {
            return ResultUtil.fail(null, "套餐不存在或已下架");
        }

        Date now = new Date();
        String orderNo = "VIP" + new java.text.SimpleDateFormat("yyyyMMddHHmmss").format(now)
                + String.format("%04d", new java.util.Random().nextInt(10000));
        MusicVipOrderEntity order = new MusicVipOrderEntity();
        order.setOrderNo(orderNo);
        order.setUserId(userId);
        order.setPackageId(pkg.getId());
        order.setPackageName(pkg.getName());
        order.setPrice(pkg.getPrice());
        order.setDurationDays(pkg.getDurationDays() == null ? 0 : pkg.getDurationDays());
        order.setPayStatus(0);
        musicMapper.insertVipOrder(order);

        MusicVipOrderEntity saved = musicMapper.getVipOrderByNo(orderNo);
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

        MusicVipOrderEntity order = musicMapper.getVipOrderByNo(orderNo.trim());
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
            MusicVipPackageEntity pkg = musicMapper.getVipPackageById(order.getPackageId());
            boolean isForeverPkg = pkg != null && "forever".equals(pkg.getPackageType());

            // 锁住用户的会员行，避免并发支付重复叠加天数
            MusicUserVipEntity vip = musicMapper.lockMusicUserVip(userId);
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
            int affected = musicMapper.markVipOrderPaid(order.getOrderNo(), "mock", transactionId);
            if (affected != 1) {
                MusicVipOrderEntity fresh = musicMapper.getVipOrderByNo(order.getOrderNo());
                return ResultUtil.success(buildVipOrderPayload(fresh == null ? order : fresh), "订单已支付，无需重复支付");
            }

            MusicUserVipEntity save = new MusicUserVipEntity();
            save.setUserId(userId);
            save.setVipLevel(1);
            save.setStartTime(vipStart);
            save.setExpireTime(expireTime);
            save.setIsForever(isForever);
            save.setLastPackageId(order.getPackageId());
            save.setLastOrderNo(order.getOrderNo());
            if (vip == null) {
                musicMapper.insertMusicUserVip(save);
            } else {
                musicMapper.updateMusicUserVip(save);
            }
            musicMapper.updateVipOrderTimes(order.getOrderNo(), base, expireTime);

            MusicVipOrderEntity fresh = musicMapper.getVipOrderByNo(order.getOrderNo());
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
        MusicUserVipEntity vip = (userId == null || userId.trim().isEmpty())
                ? null : musicMapper.getMusicUserVip(userId);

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
                packageName = musicMapper.getVipPackageName(vip.getLastPackageId());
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

    /**
     * 按歌曲 id 查询歌曲详情（播放页用）：
     * 需要会员的歌 -> 会员返回 localPlayUrl 完整地址；非会员用 localPreviewUrl 作为 localPlayUrl 返回（isPreview=true）。
     */
    @Override
    public ResultEntity getMusicDetail(int musicId, String userId) {
        MusicEntity music = musicMapper.getMusicDetail(musicId, userId);
        if (music == null) {
            return ResultUtil.fail(null, "歌曲不存在");
        }
        if (Integer.valueOf(1).equals(music.getNeedVip()) && !isVip(userId)) {
            VipMaskUtils.maskOne(music);
        }
        return ResultUtil.success(music);
    }

    /**
     * 非会员：会员专享歌曲（need_vip=1）的 localPlayUrl 换成 localPreviewUrl（试听地址），
     * isPreview=true；完整地址绝不下发。列表里没有会员专享歌曲时直接返回，不查会员表。
     */
    private List<MusicEntity> maskVipSongs(List<MusicEntity> list, String userId) {
        if (list == null || list.isEmpty() || !VipMaskUtils.hasAnyVip(list)) {
            return list;
        }
        if (isVip(userId)) {
            return list;
        }
        VipMaskUtils.mask(list);
        return list;
    }

    /**
     * @author: wuwenqiang
     * @methodsName: getKeywordMusic
     * @description: 获取搜索框中推荐的音乐
     * @return: String
     * @date: 2023-05-25 20:55
     */
    @Override
    public ResultEntity getKeywordMusic(String userId) {
        MusicEntity music = musicMapper.getKeywordMusic();
        if (music != null && !isVip(userId)) {
            VipMaskUtils.maskOne(music);
        }
        return ResultUtil.success(music);
    }

    /**
     * @author: wuwenqiang
     * @methodsName: getMusicCategory
     * @description: 获取音乐分类列表（music_category 表）
     * @return: String
     * @date: 2023-05-25 21:00
     */
    @Override
    public ResultEntity getMusicCategory() {
        return ResultUtil.success(musicMapper.getMusicCategory());
    }

    /**
     * @author: wuwenqiang
     * @methodsName: getMusicListByCategoryId
     * @description: 根据分类id获取分类下的音乐列表（music_category_relation 关联 music）
     * @return: String
     * @date: 2023-05-25 21:00
     */
    @Override
    public ResultEntity getMusicListByCategoryId(int categoryId, int pageNum, int pageSize, boolean isRedis, String userId) {
        if (pageSize > 500) pageSize = 500;
        int start = (pageNum - 1) * pageSize;
        ResultEntity resultEntity = ResultUtil.success(stripPlayUrls(maskVipSongs(musicMapper.getMusicListByCategoryId(categoryId, start, pageSize, userId), userId)));
        Long musicTotalByCategoryId = musicMapper.getMusicTotalByCategoryId(categoryId);
        resultEntity.setTotal(musicTotalByCategoryId);
        return resultEntity;
    }

    @Override
    public ResultEntity getMusicAuthorListByCategoryId(String userId,int categoryId, int pageNum, int pageSize) {
        if (pageSize > 500) pageSize = 500;
        int start = (pageNum - 1) * pageSize;
        ResultEntity resultEntity = ResultUtil.success(musicMapper.getMusicAuthorListByCategoryId(userId,categoryId, start, pageSize));
        Long singerTotal = musicMapper.getMusicAuthorTotal(categoryId);
        resultEntity.setTotal(singerTotal);
        return resultEntity;
    }

    @Override
    public ResultEntity getMusicListByAuthorId(String userId,String authorId,String authorName, int pageNum, int pageSize) {
        if (pageSize > 500) pageSize = 500;
        int start = (pageNum - 1) * pageSize;
        ResultEntity resultEntity = ResultUtil.success(maskVipSongs(musicMapper.getMusicListByAuthorId(userId,authorId,authorName, start, pageSize), userId));
        Long singerTotal = musicMapper.getMusicListByAuthorTotal(authorId,authorName);
        resultEntity.setTotal(singerTotal);
        return resultEntity;
    }


    @Override
    public ResultEntity getFavoriteAuthor(String userId,int pageNum, int pageSize){
        if (pageSize > 500) pageSize = 500;
        int start = (pageNum - 1) * pageSize;
        ResultEntity resultEntity = ResultUtil.success(musicMapper.getFavoriteAuthor(userId,start,pageSize));
        Long mySingerCount = musicMapper.getFavoriteAuthorCount(userId);
        resultEntity.setTotal(mySingerCount);
        return resultEntity;
    }

    @Override
    public ResultEntity insertFavoriteAuthor(String userId,int authorId){
        return ResultUtil.success(musicMapper.insertFavoriteAuthor(userId,authorId));
    }

    @Override
    public ResultEntity deleteFavoriteAuthor(String userId,int authorId){
        return ResultUtil.success(musicMapper.deleteFavoriteAuthor(userId,authorId));
    }

    @Override
    public ResultEntity getMusicRecord(String userId, Date startDate, Date endDate, int pageNum, int pageSize){
        if (pageSize > 500) pageSize = 500;
        int start = (pageNum - 1) * pageSize;
        ResultEntity resultEntity = ResultUtil.success(maskVipSongs(musicMapper.getMusicRecord(userId,startDate,endDate,start,pageSize), userId));
        // 总数与列表用同一套过滤条件（时间范围作用在 last_play_time 上）
        Long mySingerCount = musicMapper.getMusicRecordCount(userId, startDate, endDate);
        resultEntity.setTotal(mySingerCount);
        return resultEntity;
    }

    /**
     * @author: wuwenqiang
     * @methodsName: insertMusicRecord
     * @description: 插入播放记录
     * @return: ResultEntity
     * @date: 2023-11-20 21:52
     */
    @Override
    public ResultEntity insertMusicRecord(String userId, MusicRecordEntity musicRecordEntity){
        musicRecordEntity.setUserId(userId);
        Long id = musicMapper.insertMusicRecord(musicRecordEntity);

        // 播放统计表异步更新：不阻塞响应；失败只记日志，不影响已插入的播放记录（不回滚）
        final int musicId = musicRecordEntity.getMusicId();
        final Date playTime = new Date();
        CompletableFuture.runAsync(() -> updatePlayStat(userId, musicId, playTime));

        return ResultUtil.success(id);
    }

    /**
     * 更新两张播放统计表（用户维度 + 歌曲维度）。
     * <p>
     * 播放记录已经提交，这里失败**不影响播放记录、也不回滚**（只记 warning，靠对账脚本兜底）；
     * 与 FastAPI 的 _update_play_stat_async 逻辑一致。
     */
    private void updatePlayStat(String userId, int musicId, Date playTime) {
        try {
            musicMapper.incrementMusicUserPlayStat(userId, musicId, playTime);
            musicMapper.incrementMusicPlayStat(musicId, playTime);
            log.info("播放统计已更新: userId={}, musicId={}", userId, musicId);
        } catch (Exception e) {
            log.warn("播放统计更新失败（播放记录不受影响）: userId={}, musicId={}, err={}",
                    userId, musicId, e.getMessage());
        }
    }

    /**
     * @author: wuwenqiang
     * @methodsName: insertMusicLike
     * @description: 插入播放记录
     * @return: ResultEntity
     * @date: 2024-01-05 21:50
     */
    @Override
    public ResultEntity insertMusicLike(String userId, int musicId){
        return ResultUtil.success(musicMapper.insertMusicLike(userId, musicId));
    }

    /**
     * @author: wuwenqiang
     * @methodsName: deleteMusicLike
     * @description: 删除收藏
     * @return: ResultEntity
     * @date: 2024-01-05 21:50
     */
    @Override
    public ResultEntity deleteMusicLike(String userId, int id){
        return ResultUtil.success(musicMapper.deleteMusicLike(userId,id));
    }

    /**
     * @author: wuwenqiang
     * @methodsName: getMusicLike
     * @description: 查询收藏
     * @return: ResultEntity
     * @date: 2024-01-05 21:50
     */
    @Override
    public ResultEntity getMusicLike(String userId, int pageNum, int pageSize){
        if (pageSize > 500) pageSize = 500;
        int start = (pageNum - 1) * pageSize;
        ResultEntity resultEntity = ResultUtil.success(maskVipSongs(musicMapper.getMusicLike(userId,start,pageSize), userId));
        Long mySingerCount = musicMapper.getMusicLikeCount(userId);
        resultEntity.setTotal(mySingerCount);
        return resultEntity;
    }

    /**
     * @author: wuwenqiang
     * @methodsName: getMusicLike
     * @description: 查询收藏
     * @return: ResultEntity
     * @date: 2024-01-27 16:57
     */
    @Override
    public ResultEntity searchMusic(String userId, String keyword, int pageNum, int pageSize){
        // 老签名：默认普通模式，保持原逻辑
        return searchMusic(userId, keyword, pageNum, pageSize, "normal", null);
    }

    @Override
    public ResultEntity searchMusic(String userId, String keyword, int pageNum, int pageSize,
                                    String searchMode, String modelId) {
        if (pageSize > 500) pageSize = 500;
        if (pageNum < 1) pageNum = 1;

        // 普通模式：完全保持原逻辑（song_name / author_name / album_name 模糊匹配）
        if (!"smart".equalsIgnoreCase(searchMode)) {
            return normalSearch(userId, keyword, pageNum, pageSize, null);
        }
        return smartSearch(userId, keyword, pageNum, pageSize, modelId);
    }

    /** 普通搜索（智能模式的降级目标） */
    private ResultEntity normalSearch(String userId, String keyword, int pageNum, int pageSize, String msg) {
        int start = (pageNum - 1) * pageSize;
        ResultEntity resultEntity = ResultUtil.success(stripPlayUrls(maskVipSongs(musicMapper.searchMusic(userId, keyword, start, pageSize), userId)));
        resultEntity.setTotal(musicMapper.searchMusicCount(keyword));
        if (msg != null) {
            resultEntity.setMsg(msg);
        }
        return resultEntity;
    }

    /**
     * 智能搜索：按 keyword 复用缓存 → 没有则生成 → 校验 → 分页执行。
     * <p>
     * 任何一步拿不到有效 SQL（未传参、模型不可用、无查询条件、条件不合法、执行失败）
     * 都回落到普通搜索，并在 msg 里给出可读提示；异常细节只写日志。
     */
    private ResultEntity smartSearch(String userId, String keyword, int pageNum, int pageSize,
                                     String modelId) {
        if (!org.springframework.util.StringUtils.hasText(modelId)) {
            return normalSearch(userId, keyword, pageNum, pageSize, "智能搜索缺少 modelId，已使用普通搜索");
        }
        String cacheKey = keyword.trim();

        try {
            // ---- 1. 复用：按关键词查缓存（命中就直接套 LIMIT 分页，不再调大模型）----
            MusicSearchSqlEntity cached = musicMapper.getMusicSearchSqlByKeyword(cacheKey, userId);
            if (cached != null) {
                String reason = SqlConditionValidator.validate(cached.getSqlCondition());
                if (reason == null) {
                    // 兼容存量的老缓存行：full_sql 为空时补一份完整 SQL
                    if (cached.getFullSql() == null || cached.getFullSql().trim().isEmpty()) {
                        cached.setFullSql(MusicSmartSqlBuilder.baseSql(cached.getSqlCondition()));
                        musicMapper.insertMusicSearchSql(cached);
                    }
                    try {
                        log.info("[SmartSearch] 命中关键词缓存: keyword={}, userId={}", cacheKey, userId);
                        return executeSmartQuery(userId, keyword, pageNum, pageSize,
                                cached.getSqlCondition(), "智能搜索：复用已保存的查询条件");
                    } catch (Exception e) {
                        log.warn("[SmartSearch] 缓存 SQL 执行失败，删除缓存后重新生成: {}", e.getMessage());
                        musicMapper.deleteMusicSearchSql(cacheKey, userId);
                    }
                } else {
                    log.warn("[SmartSearch] 缓存的查询条件不合法（{}），重新生成", reason);
                    musicMapper.deleteMusicSearchSql(cacheKey, userId);
                }
            }

            // ---- 2. 生成：按 modelId 取模型配置，调用大模型 ----
            ChatModelEntity modelConfig = musicMapper.getChatModelById(modelId.trim());
            if (modelConfig == null) {
                return normalSearch(userId, keyword, pageNum, pageSize,
                        "智能搜索模型不存在或已禁用，已使用普通搜索");
            }

            Map<String, Object> intent = llmSearchService.generateMusicSql(modelConfig, userId, keyword);
            if (intent == null) {
                return normalSearch(userId, keyword, pageNum, pageSize,
                        "智能搜索未生成有效查询条件，已使用普通搜索");
            }

            String action = intent.get("action") == null ? "" : String.valueOf(intent.get("action"));
            String condition = intent.get("sql_condition") == null
                    ? "" : String.valueOf(intent.get("sql_condition")).trim();
            if (!"search".equals(action)) {
                log.info("[SmartSearch] 大模型判定非查询意图: {}", action);
                return normalSearch(userId, keyword, pageNum, pageSize,
                        "智能搜索未识别出查询意图，已使用普通搜索");
            }
            if (condition.isEmpty()) {
                return normalSearch(userId, keyword, pageNum, pageSize,
                        "智能搜索未生成有效查询条件，已使用普通搜索");
            }

            // ---- 3. 校验：只读白名单 ----
            String reason = SqlConditionValidator.validate(condition);
            if (reason != null) {
                log.warn("[SmartSearch] 生成的查询条件不合法: {} | condition={}", reason, condition);
                return normalSearch(userId, keyword, pageNum, pageSize,
                        "智能搜索生成的查询条件不合法（" + reason + "），已使用普通搜索");
            }

            // ---- 4. 写缓存 ----
            MusicSearchSqlEntity cache = new MusicSearchSqlEntity();
            cache.setUserId(userId);
            cache.setKeyword(cacheKey);
            cache.setModelId(modelId.trim());
            cache.setSqlCondition(condition);
            // 同时存一份拼装后的完整 SQL（不含 LIMIT），方便在库里直接看到最终语句；执行仍走 sql_condition
            cache.setFullSql(MusicSmartSqlBuilder.baseSql(condition));
            cache.setSearchKeyword(asString(intent.get("search_keyword")));
            cache.setSearchType(asString(intent.get("search_type")));
            cache.setExplanation(asString(intent.get("explanation")));
            musicMapper.insertMusicSearchSql(cache);

            // ---- 5. 分页执行 ----
            try {
                return executeSmartQuery(userId, keyword, pageNum, pageSize, condition,
                        "智能搜索：已生成查询条件");
            } catch (Exception e) {
                log.error("[SmartSearch] 执行生成的 SQL 失败: {}", e.getMessage(), e);
                musicMapper.deleteMusicSearchSql(cacheKey, userId);
                return normalSearch(userId, keyword, pageNum, pageSize,
                        "智能搜索执行失败，已使用普通搜索");
            }
        } catch (Exception e) {
            log.error("[SmartSearch] 智能搜索异常，降级普通搜索: {}", e.getMessage(), e);
            return normalSearch(userId, keyword, pageNum, pageSize, "智能搜索异常，已使用普通搜索");
        }
    }

    /** 执行大模型生成的查询条件（条件已校验，占位符转成 MyBatis #{}） */
    private ResultEntity executeSmartQuery(String userId, String keyword, int pageNum, int pageSize,
                                           String condition, String msg) {
        String mybatisCondition = SqlConditionValidator.toMybatisCondition(condition);
        String likeKeyword = "%" + keyword + "%";
        int start = (pageNum - 1) * pageSize;

        Long total = musicMapper.searchMusicByConditionCount(mybatisCondition, userId, likeKeyword);
        List<MusicEntity> musicList = musicMapper.searchMusicByCondition(mybatisCondition, userId, likeKeyword, start, pageSize);

        ResultEntity resultEntity = ResultUtil.success(stripPlayUrls(maskVipSongs(musicList, userId)));
        resultEntity.setTotal(total == null ? 0L : total);
        resultEntity.setMsg(msg);
        return resultEntity;
    }

    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    @Override
    public ResultEntity queryMusic(String songName, String authorName, String albumName, String language, Date publishStart, String label, int pageNum, int pageSize, String userId) {
        if (pageSize > 500) pageSize = 500;
        int start = (pageNum - 1) * pageSize;
        ResultEntity resultEntity = ResultUtil.success(maskVipSongs(musicMapper.queryMusic(songName, authorName, albumName, language, publishStart, label, start, pageSize), userId));
        Long total = musicMapper.queryMusicCount(songName, authorName, albumName, language, publishStart, label);
        resultEntity.setTotal(total);
        return resultEntity;
    }

    /**
     * @author: wuwenqiang
     * @methodsName: getMusicAuthorCategory
     * @description: 查询歌手分类
     * @return: ResultEntity
     * @date: 2024-01-27 16:57
     */
    @Override
    public ResultEntity getMusicAuthorCategory(){
        return ResultUtil.success(musicMapper.getMusicAuthorCategory());
    }

    /**
     * @author: wuwenqiang
     * @methodsName: getFavoriteDirectory
     * @description: 获取收藏夹目录
     * @return: ResultEntity
     * @date: 2024-06-2 11:14
     */
    @Override
    public ResultEntity getFavoriteDirectory(String userId,Long musicId) {
        List<MusicFavoriteDirectoryEntity> favoriteDirectory = musicMapper.getFavoriteDirectory(userId, musicId);
        return ResultUtil.success(favoriteDirectory);
    }

    /**
     * @author: wuwenqiang
     * @methodsName: getMusicListByFavoriteId
     * @description: 根据收藏夹id查询音乐列表
     * @return: ResultEntity
     * @date: 2024-06-2 11:15
     */
    @Override
    public ResultEntity getMusicListByFavoriteId(String userId,Long favoriteId,int pageNum,int pageSize) {
        ResultEntity resultEntity = ResultUtil.success(maskVipSongs(musicMapper.getMusicListByFavoriteId(userId,favoriteId,(pageNum - 1) * pageSize,pageSize), userId));
        resultEntity.setTotal(musicMapper.getMusicCountByFavoriteId(favoriteId));
        return resultEntity;
    }

    /**
     * @author: wuwenqiang
     * @methodsName: insertFavoriteDirectory
     * @description: 创建音乐收藏夹
     * @return: ResultEntity
     * @date: 2024-06-2 11:15
     */
    @Override
    public ResultEntity insertFavoriteDirectory(String userId, MusicFavoriteDirectoryEntity favoriteDirectoryEntity) {
        String uid = userId;
        favoriteDirectoryEntity.setUserId(uid);
        musicMapper.insertFavoriteDirectory(favoriteDirectoryEntity);
        return ResultUtil.success(musicMapper.getFavoriteDirectoryById(favoriteDirectoryEntity.getId()));
    }

    /**
     * @author: wuwenqiang
     * @methodsName: deleteFavoriteDirectory
     * @description: 删除音乐收藏夹
     * @return: ResultEntity
     * @date: 2024-06-2 11:16
     */
    @Transactional
    @Override
    public ResultEntity deleteFavoriteDirectory(String userId, Long favoriteId) {
        musicMapper.deleteMusicFavoriteByFavoriteId(userId,favoriteId);
        return ResultUtil.success(musicMapper.deleteFavoriteDirectory(userId,favoriteId));
    }

    /**
     * @author: wuwenqiang
     * @methodsName: updateFavoriteDirectory
     * @description: 更改音乐收藏夹名称
     * @return: ResultEntity
     * @date: 2024-06-2 11:16
     */
    @Override
    public ResultEntity updateFavoriteDirectory(String userId, Long favoriteId,String name) {
        return ResultUtil.success(musicMapper.updateFavoriteDirectory(userId,favoriteId,name));
    }

    /**
     * @author: wuwenqiang
     * @methodsName: insertMusicFavorite
     * @description: 插入音乐收藏，先删除原有的音乐收藏，再插入
     * @return: ResultEntity
     * @date: 2024-06-2 11:17
     */
    @Override
    public ResultEntity insertMusicFavorite(String userId,Long musicId, List<MusicFavoriteEntity> myMusicFavoriteEntityList) {
        Long deleteLength = musicMapper.deleteMusicFavorite(userId, musicId);
        if(myMusicFavoriteEntityList.size() == 0){
            return ResultUtil.success(deleteLength);
        }else{
            myMusicFavoriteEntityList.forEach(item->{
                item.setUserId(userId);
                item.setMusicId(musicId);
            });
            return ResultUtil.success(musicMapper.insertMusicFavorite(myMusicFavoriteEntityList));
        }
    }

    /**
     * @author: wuwenqiang
     * @methodsName: insertMusicFavorite
     * @description: 查询音乐是否收藏
     * @return: ResultEntity
     * @date: 2024-06-2 11:17
     */
    @Override
    public ResultEntity isMusicFavorite(String userId,Long musicId) {
        return ResultUtil.success(musicMapper.isMusicFavorite(userId,musicId));
    }

    /**
     * @author: wuwenqiang
     * @methodsName: getRecommendMusic
     * @description: 猜你喜欢：根据 musicId 或 authorId 推荐音乐（前5条）
     * @return: ResultEntity
     */
    @Override
    public ResultEntity getRecommendMusic(Integer musicId, String authorId, String userId) {
        if (musicId != null && authorId != null) {
            return ResultUtil.fail(null, "musicId 和 authorId 互斥，只能传一个");
        }
        if (musicId == null && authorId == null) {
            return ResultUtil.fail(null, "必须传入 musicId 或 authorId 其中一个");
        }

        List<MusicEntity> list;
        if (musicId != null) {
            // 传入 musicId：查该歌曲的 label 和 author_id
            MusicEntity music = musicMapper.getMusicById(musicId);
            if (music == null) {
                return ResultUtil.success(new ArrayList<>());
            }
            if (music.getLabel() != null && !music.getLabel().trim().isEmpty()) {
                // label 有值：按标签匹配（逗号分隔），排除当前歌曲
                List<String> labels = new ArrayList<>();
                for (String l : music.getLabel().split(",")) {
                    String t = l.trim();
                    if (!t.isEmpty()) {
                        labels.add(t);
                    }
                }
                list = musicMapper.getRecommendMusicByLabels(musicId, labels, userId, 0, 5);
            } else {
                // label 无值：按该歌曲作者查询，排除当前歌曲
                String aid = music.getAuthorId() != null ? music.getAuthorId() : "";
                list = musicMapper.getRecommendMusicByAuthorId(aid, musicId, userId, 0, 5);
            }
        } else {
            // 传入 authorId：按作者查询，不排除
            list = musicMapper.getRecommendMusicByAuthorId(authorId, 0, userId, 0, 5);
        }

        ResultEntity resultEntity = ResultUtil.success(maskVipSongs(list, userId));
        resultEntity.setTotal((long) list.size());
        return resultEntity;
    }
}
