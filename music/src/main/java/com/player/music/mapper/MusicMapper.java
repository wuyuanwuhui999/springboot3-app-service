package com.player.music.mapper;

import com.player.common.entity.LogEntity;
import com.player.music.entity.*;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.util.Date;
import java.util.List;

@Repository
public interface MusicMapper {
    MusicEntity getKeywordMusic();

    List<MusicCategoryEntity> getMusicCategory();

    List<MusicEntity> getMusicListByCategoryId(int categoryId,int start,int pageSize,String userId);

    Long getMusicTotalByCategoryId(int categoryId);

    List<MusicAuthorEntity> getMusicAuthorListByCategoryId(String userId, int categoryId, int start, int pageSize);

    Long getMusicAuthorTotal(int categoryId);

    List<MusicEntity> getMusicListByAuthorId(String userId,String authorId,String authorName, int start, int pageSize);

    Long getMusicListByAuthorTotal(String authorId,String authorName);

    List<MusicAuthorEntity> getFavoriteAuthor(String userId, int start, int pageSize);

    Long getFavoriteAuthorCount(String userId);

    Long insertFavoriteAuthor(String userId,int authorId);

    Long deleteFavoriteAuthor(String userId,int authorId);

    List<MusicEntity> getMusicRecord(String userId, Date startDate,Date endDate, int start, int pageSize);

    Long getMusicRecordCount(String userId, Date startDate, Date endDate);

    Long insertMusicRecord(MusicRecordEntity myMusicRecordEntity);

    /**
     * 用户播放记录统计表自增（user_id,music_id 唯一，播放一次 +1，同时刷新 last_play_time / update_time）
     */
    Long incrementMusicUserPlayStat(String userId, int musicId, Date playTime);

    /**
     * 歌曲播放记录统计表自增（music_id 唯一，播放一次 +1，同时刷新 last_play_time / update_time）
     */
    Long incrementMusicPlayStat(int musicId, Date playTime);

    Long insertMusicLike(String userId,int musicId);

    Long deleteMusicLike(String userId,int musicId);

    List<MusicEntity> getMusicLike(String userId, int start, int pageSize);

    Long getMusicLikeCount(String userId);

    List<MusicEntity> searchMusic(String userId,String keyword, int start, int pageSize);

    Long searchMusicCount(String keyword);

    // ==================== 智能搜索（searchMode=smart） ====================

    /** 按 modelId 取 chat_model 配置（disabled = 0 才算可用），与 agent 模块同一张表 */
    com.player.common.entity.ChatModelEntity getChatModelById(@Param("modelId") String modelId);

    /** 按关键词取智能搜索 SQL 缓存（同一 keyword + userId 一条） */
    MusicSearchSqlEntity getMusicSearchSqlByKeyword(@Param("keyword") String keyword, @Param("userId") String userId);

    /** 写入/覆盖智能搜索 SQL 缓存（唯一键 keyword + user_id，冲突则更新） */
    int insertMusicSearchSql(MusicSearchSqlEntity entity);

    /** 删除智能搜索 SQL 缓存（执行失败时调用，下次重新生成） */
    int deleteMusicSearchSql(@Param("keyword") String keyword, @Param("userId") String userId);

    /** 按大模型生成的 WHERE 条件分页查询（sqlCondition 已经过 SqlConditionValidator 校验） */
    List<MusicEntity> searchMusicByCondition(@Param("sqlCondition") String sqlCondition,
                                             @Param("userId") String userId,
                                             @Param("keyword") String keyword,
                                             @Param("start") int start,
                                             @Param("pageSize") int pageSize);

    /** 按大模型生成的 WHERE 条件统计总数 */
    Long searchMusicByConditionCount(@Param("sqlCondition") String sqlCondition,
                                     @Param("userId") String userId,
                                     @Param("keyword") String keyword);

    List<MusicAuthorCategoryEntity> getMusicAuthorCategory();

    List<MusicFavoriteDirectoryEntity> getFavoriteDirectory(String userId, Long musicId);

    List<MusicEntity> getMusicListByFavoriteId(String userId,Long favoriteId,int start,int pageSize);

    Long getMusicCountByFavoriteId(Long favoriteId);

    Long deleteFavoriteDirectory(String userId, Long favoriteId);

    Long updateFavoriteDirectory(String userId, Long favoriteId, String name);

    Long insertFavoriteDirectory(MusicFavoriteDirectoryEntity favoriteDirectoryEntity);

    MusicFavoriteDirectoryEntity getFavoriteDirectoryById(Long id);

    Long insertMusicFavorite(List<MusicFavoriteEntity> myMusicFavoriteEntityList);

    Long deleteMusicFavorite(String userId,Long musicId);

    Long deleteMusicFavoriteByFavoriteId(String userId,Long favoriteId);

    Long isMusicFavorite(String userId,Long musicId);

    List<MusicEntity> queryMusic(String songName, String authorName, String albumName, String language, Date publishStart, String label, int start, int pageSize);

    Long queryMusicCount(String songName, String authorName, String albumName, String language, Date publishStart, String label);

    MusicEntity getMusicById(int musicId);

    List<MusicEntity> getRecommendMusicByLabels(@Param("musicId") int musicId, @Param("labels") List<String> labels, @Param("userId") String userId, @Param("start") int start, @Param("pageSize") int pageSize);

    List<MusicEntity> getRecommendMusicByAuthorId(@Param("authorId") String authorId, @Param("excludeMusicId") int excludeMusicId, @Param("userId") String userId, @Param("start") int start, @Param("pageSize") int pageSize);

    /** 按 id 查歌曲详情（含当前用户点赞状态，返回完整播放地址字段，服务层再按会员身份掩码） */
    MusicEntity getMusicDetail(@Param("musicId") int musicId, @Param("userId") String userId);

    /** 会员套餐列表（music_vip_package，按 sort 升序、id 升序） */
    List<MusicVipPackageEntity> getVipPackageList();

    /** 按套餐 id 取套餐名称（music_vip_package.name） */
    String getVipPackageName(@Param("packageId") Integer packageId);

    /** 查用户的会员记录（music_user_vip，一人一条；没有记录返回 null） */
    MusicUserVipEntity getMusicUserVip(@Param("userId") String userId);

    /** 按 id 取套餐（含下架的；下单/支付时用） */
    MusicVipPackageEntity getVipPackageById(@Param("packageId") Integer packageId);

    /** 新增会员订单（待支付） */
    int insertVipOrder(MusicVipOrderEntity order);

    /** 按订单号查订单 */
    MusicVipOrderEntity getVipOrderByNo(@Param("orderNo") String orderNo);

    /** 订单 待支付 -> 已支付（幂等：只更新 pay_status=0 的行，返回受影响行数） */
    int markVipOrderPaid(@Param("orderNo") String orderNo,
                         @Param("payType") String payType,
                         @Param("transactionId") String transactionId);

    /** 回填订单的 vip_start_time / vip_expire_time */
    int updateVipOrderTimes(@Param("orderNo") String orderNo,
                            @Param("vipStartTime") Date vipStartTime,
                            @Param("vipExpireTime") Date vipExpireTime);

    /** 锁住用户的会员行（SELECT ... FOR UPDATE），避免并发支付重复叠加 */
    MusicUserVipEntity lockMusicUserVip(@Param("userId") String userId);

    /** 新增用户会员记录 */
    int insertMusicUserVip(MusicUserVipEntity vip);

    /** 更新用户会员记录（到期时间 / 最近套餐 / 最近订单） */
    int updateMusicUserVip(MusicUserVipEntity vip);
}