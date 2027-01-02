package com.player.music.service.imp;

import com.alibaba.fastjson2.JSON;
import com.player.common.entity.ResultEntity;
import com.player.common.entity.ResultUtil;
import com.player.common.entity.UserEntity;
import com.player.music.entity.MusicAuthorEntity;
import com.player.music.entity.MusicEntity;
import com.player.music.entity.MusicFavoriteDirectoryEntity;
import com.player.music.entity.MusicFavoriteEntity;
import com.player.music.entity.MusicRecordEntity;
import com.player.music.entity.MusicRecordDurationEntity;
import com.player.music.entity.MusicSearchSqlEntity;
import com.player.music.mapper.MusicMapper;
import com.player.music.service.IMusicService;
import com.player.music.service.LlmSearchService;
import com.player.music.utils.MusicSmartSqlBuilder;
import com.player.music.utils.SqlConditionValidator;
import com.player.music.utils.VipMaskUtils;
import com.player.music.entity.UserVipEntity;
import com.player.common.entity.ChatModelEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Set;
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
            UserVipEntity vip = musicMapper.getUserVip(userId);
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
     * 当前用户是否已购买某首单曲（user_music_purchase，永久有效；查询失败按未购买处理，宁可多给试听）。
     */
    private boolean isPurchased(String userId, Long musicId) {
        if (musicId == null) {
            return false;
        }
        int id = musicId.intValue();
        return purchasedMusicIds(userId, java.util.Collections.singletonList(id)).contains(id);
    }

    /**
     * 批量查列表里 needVip=1 的歌中，用户已经购买的单曲 id（一次 SQL；查询失败按都没买处理）。
     */
    private Set<Integer> purchasedIdsInList(String userId, List<MusicEntity> list) {
        Set<Integer> purchased = new HashSet<>();
        if (userId == null || userId.trim().isEmpty() || list == null || list.isEmpty()) {
            return purchased;
        }
        List<Integer> needIds = new ArrayList<>();
        for (MusicEntity m : list) {
            if (m != null && Integer.valueOf(1).equals(m.getNeedVip()) && m.getId() != null
                    && !needIds.contains(m.getId())) {
                needIds.add(m.getId().intValue());
            }
        }
        if (needIds.isEmpty()) {
            return purchased;
        }
        try {
            return purchasedMusicIds(userId, needIds);
        } catch (Exception e) {
            log.warn("批量查询已购单曲失败，按未购买处理: {}", e.getMessage());
            return purchased;
        }
    }

    /** 按 musicId 列表查已购的歌曲 id（一次 SQL；查询失败按都没买处理） */
    private Set<Integer> purchasedMusicIds(String userId, List<Integer> musicIds) {
        Set<Integer> purchased = new HashSet<>();
        if (userId == null || userId.trim().isEmpty() || musicIds == null || musicIds.isEmpty()) {
            return purchased;
        }
        try {
            List<Integer> rows = musicMapper.selectPurchasedMusicIds(userId, musicIds);
            if (rows != null) {
                purchased.addAll(rows);
            }
        } catch (Exception e) {
            log.warn("查询已购单曲失败，按未购买处理: {}", e.getMessage());
        }
        return purchased;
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
     * 按歌曲 id 查询歌曲详情（播放页用）。
     * <p>
     * 播放权限（need_vip=1 的会员歌）—— 会员 <b>或</b> 已购该单曲，二者满足其一即可播完整版：
     * 有效会员（user_vip）或已购买该单曲（user_music_purchase，永久有效） -> 完整 localPlayUrl；
     * 都不是 -> localPlayUrl 置 null（前端用 localPreviewUrl 播试听并弹购买提示），isPreview=true；
     * 免费歌（need_vip=0）任何人都给完整 localPlayUrl。
     * <p>
     * 另返回两个标识给前端（2026-01 新增，按当前用户真实状态返回，免费歌/未登录也返回）：
     * isVip（是否有效会员，读 user_vip）、isPurchased（是否已购该单曲，读 user_music_purchase）。
     * 前端判断「能否播完整版」= isVip || isPurchased（等价于 localPlayUrl 是否为空）。
     */
    @Override
    public ResultEntity getMusicDetail(int musicId, String userId) {
        MusicEntity music = musicMapper.getMusicDetail(musicId, userId);
        if (music == null) {
            return ResultUtil.fail(null, "歌曲不存在");
        }
        boolean isVip = isVip(userId);
        boolean purchased = isPurchased(userId, music.getId());
        if (Integer.valueOf(1).equals(music.getNeedVip()) && !isVip && !purchased) {
            VipMaskUtils.maskOne(music);
        }
        music.setIsVip(isVip);
        music.setIsPurchased(purchased);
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
        // 非会员：已购买的单曲（永久有效）不屏蔽，其余会员歌给试听
        VipMaskUtils.mask(list, purchasedIdsInList(userId, list));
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
        if (music != null && !isVip(userId) && !isPurchased(userId, music.getId())) {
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
    public ResultEntity getMusicAuthorByAuthorId(String userId, String authorId) {
        if (authorId == null || authorId.trim().isEmpty()) {
            return ResultUtil.fail(null, "歌手ID不能为空");
        }
        int authorIdInt;
        try {
            authorIdInt = Integer.parseInt(authorId.trim());
        } catch (NumberFormatException e) {
            return ResultUtil.fail(null, "歌手ID格式不正确");
        }
        MusicAuthorEntity author = musicMapper.getMusicAuthorByAuthorId(userId, authorIdInt);
        if (author == null) {
            return ResultUtil.fail(null, "歌手不存在");
        }
        return ResultUtil.success(author);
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
        // insert 由 MyBatis useGeneratedKeys 把自增主键回填到 musicRecordEntity.id（返回值是影响行数，不是主键）
        musicMapper.insertMusicRecord(musicRecordEntity);

        // 播放统计表异步更新：不阻塞响应；失败只记日志，不影响已插入的播放记录（不回滚）
        final int musicId = musicRecordEntity.getMusicId();
        // 前端从分类列表播放时会带 categoryId；不带（搜索/收藏夹等）就不写类别统计表
        final Integer categoryId = musicRecordEntity.getCategoryId();
        final Date playTime = new Date();
        CompletableFuture.runAsync(() -> updatePlayStat(userId, musicId, playTime, categoryId));

        // 返回插入的完整记录（前端从 data.id 拿 music_record.id，播放结束/切歌/退App 时上报时长用）
        // 注意：music_record.id 由 MyBatis useGeneratedKeys 回填到 entity.id，不能用 mapper 的返回值
        // （insert 语句返回值是影响行数 1，不是主键）
        musicRecordEntity.setPlayDuration(0);
        musicRecordEntity.setCreateTime(playTime);
        musicRecordEntity.setUpdateTime(playTime);
        return ResultUtil.success(musicRecordEntity, "播放记录添加成功");
    }


    /**
     * 上报播放时长（播完 / 切歌 / 退出 App 时调用，用 insertMusicRecord 返回的 recordId）。
     * <p>
     * - 覆盖式：只增不减（内部取 max(旧值, 新值)），重复上报同值幂等（delta=0 不更新统计）；
     * - 差值 delta 异步累加到 4 张统计表的 total_play_duration（不动 play_count）；
     * - 上限：不超过 music.duration（若 > 0），防前端 bug / 恶意上报。
     */
    @Override
    @Transactional
    public ResultEntity updateMusicRecordPlayDuration(String userId, MusicRecordDurationEntity durationEntity) {
        try {
            if (userId == null || userId.isEmpty()) {
                return ResultUtil.fail(null, "用户ID不能为空");
            }
            if (durationEntity == null || durationEntity.getRecordId() == null || durationEntity.getRecordId() <= 0) {
                return ResultUtil.fail(null, "播放记录ID不能为空");
            }
            if (durationEntity.getPlayDuration() == null || durationEntity.getPlayDuration() < 0) {
                return ResultUtil.fail(null, "播放时长不能为负数");
            }

            long recordId = durationEntity.getRecordId();
            // 行锁读旧值（SELECT ... FOR UPDATE），同一 record 并发上报时串行化
            MusicRecordEntity record = musicMapper.getMusicRecordForUpdate(recordId, userId);
            if (record == null) {
                return ResultUtil.fail(null, "播放记录不存在: recordId=" + recordId);
            }

            int oldDuration = record.getPlayDuration() == null ? 0 : record.getPlayDuration();
            int newDuration = durationEntity.getPlayDuration();

            // 上限：不超过歌曲总时长（music.duration，秒）
            Integer musicTotal = musicMapper.getMusicDuration(record.getMusicId());
            if (musicTotal != null && musicTotal > 0 && newDuration > musicTotal) {
                newDuration = musicTotal;
            }

            // 只增不减：重复上报同值/更小值直接幂等返回
            if (newDuration <= oldDuration) {
                Map<String, Object> data = new HashMap<>();
                data.put("recordId", recordId);
                data.put("playDuration", oldDuration);
                data.put("addedDuration", 0);
                return ResultUtil.success(data, "播放时长已是最新");
            }

            int delta = newDuration - oldDuration;
            musicMapper.updateMusicRecordPlayDuration(recordId, newDuration);

            // 统计表异步累加时长：不阻塞响应、失败只记日志，不影响明细更新（不回滚）
            final Date playTime = record.getCreateTime() == null ? new Date() : record.getCreateTime();
            final Integer categoryId = record.getCategoryId();
            final int musicId = record.getMusicId();
            final int addDuration = delta;
            CompletableFuture.runAsync(() -> updatePlayDurationStat(userId, musicId, categoryId, addDuration, playTime));

            Map<String, Object> data = new HashMap<>();
            data.put("recordId", recordId);
            data.put("playDuration", newDuration);
            data.put("addedDuration", delta);
            return ResultUtil.success(data, "播放时长已更新");
        } catch (Exception e) {
            log.error("上报播放时长失败: recordId={}, err={}", durationEntity == null ? null : durationEntity.getRecordId(), e.getMessage());
            return ResultUtil.fail(null, "上报播放时长失败: " + e.getMessage());
        }
    }

    /**
     * 异步累加播放时长到 4 张统计表的 total_play_duration（不动 play_count）。
     * 与 FastAPI 的 _update_play_duration_stat_async 逻辑一致；categoryId 为空时只更新两张「歌/用户×歌」表。
     */
    private void updatePlayDurationStat(String userId, int musicId, Integer categoryId, int duration, Date playTime) {
        try {
            musicMapper.incrementMusicUserPlayStatDuration(userId, musicId, duration, playTime);
            musicMapper.incrementMusicPlayStatDuration(musicId, duration, playTime);
            if (categoryId != null && categoryId > 0) {
                musicMapper.incrementCategoryPlayStatDuration(categoryId, duration, playTime);
                musicMapper.incrementMusicUserCategoryPlayStatDuration(userId, categoryId, duration, playTime);
            }
            log.info("播放时长统计已更新: userId={}, musicId={}, categoryId={}, duration=+{}",
                    userId, musicId, categoryId, duration);
        } catch (Exception e) {
            log.warn("播放时长统计更新失败（明细不受影响）: userId={}, musicId={}, categoryId={}, duration=+{}, err={}",
                    userId, musicId, categoryId, duration, e.getMessage());
        }
    }

    /**
     * 更新两张播放统计表（用户维度 + 歌曲维度）。
     * <p>
     * 播放记录已经提交，这里失败**不影响播放记录、也不回滚**（只记 warning，靠对账脚本兜底）；
     * 与 FastAPI 的 _update_play_stat_async 逻辑一致。
     */
    private void updatePlayStat(String userId, int musicId, Date playTime, Integer categoryId) {
        try {
            musicMapper.incrementMusicUserPlayStat(userId, musicId, playTime);
            musicMapper.incrementMusicPlayStat(musicId, playTime);
            // 类别维度：只有前端传了 categoryId 才写（不传则不写这两张表）
            if (categoryId != null && categoryId > 0) {
                musicMapper.incrementCategoryPlayStat(categoryId, playTime);
                musicMapper.incrementMusicUserCategoryPlayStat(userId, categoryId, playTime);
            }
            log.info("播放统计已更新: userId={}, musicId={}, categoryId={}", userId, musicId, categoryId);
        } catch (Exception e) {
            log.warn("播放统计更新失败（播放记录不受影响）: userId={}, musicId={}, categoryId={}, err={}",
                    userId, musicId, categoryId, e.getMessage());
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
     * @description: 猜你喜欢（播放热度榜）：从 music_play_stat 取 musicId，关联 music 表取歌曲，按 play_count 降序分页
     * @return: ResultEntity（total 为总数，每条含 isLike；列表不返回播放地址）
     */
    @Override
    public ResultEntity getRecommendMusic(int pageNum, int pageSize, String userId) {
        if (pageNum < 1) {
            pageNum = 1;
        }
        if (pageSize < 1) {
            pageSize = 10;
        }
        if (pageSize > 500) {
            pageSize = 500;
        }
        int start = (pageNum - 1) * pageSize;

        // 列表类接口统一：非会员掩码（B 方案）+ 不下发播放地址
        List<MusicEntity> list = stripPlayUrls(maskVipSongs(musicMapper.getRecommendMusic(userId, start, pageSize), userId));
        ResultEntity resultEntity = ResultUtil.success(list);
        resultEntity.setTotal(musicMapper.getRecommendMusicTotal());
        return resultEntity;
    }
}
