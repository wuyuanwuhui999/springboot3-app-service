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

    /** 根据第三方歌手id（music_authors.author_id）查歌手信息 + 歌曲数 + 当前用户收藏状态 */
    MusicAuthorEntity getMusicAuthorByAuthorId(@Param("userId") String userId, @Param("authorId") int authorId);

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

    /** 播放时长上报：按 id + user_id 行锁读播放记录（SELECT ... FOR UPDATE） */
    MusicRecordEntity getMusicRecordForUpdate(@Param("recordId") long recordId, @Param("userId") String userId);

    /** 取歌曲总时长（music.duration，秒），上报时长上限校验用 */
    Integer getMusicDuration(int musicId);

    /** 覆盖更新播放记录的播放时长（同时刷新 update_time） */
    Long updateMusicRecordPlayDuration(@Param("recordId") long recordId, @Param("playDuration") int playDuration);

    /** 用户维度统计表累加播放时长（不动 play_count） */
    Long incrementMusicUserPlayStatDuration(@Param("userId") String userId, @Param("musicId") int musicId,
                                            @Param("duration") int duration, @Param("playTime") Date playTime);

    /** 歌曲维度统计表累加播放时长（不动 play_count） */
    Long incrementMusicPlayStatDuration(@Param("musicId") int musicId, @Param("duration") int duration,
                                        @Param("playTime") Date playTime);

    /** 类别维度统计表累加播放时长（不动 play_count） */
    Long incrementCategoryPlayStatDuration(@Param("categoryId") int categoryId, @Param("duration") int duration,
                                           @Param("playTime") Date playTime);

    /** 用户×类别统计表累加播放时长（不动 play_count） */
    Long incrementMusicUserCategoryPlayStatDuration(@Param("userId") String userId, @Param("categoryId") int categoryId,
                                                    @Param("duration") int duration, @Param("playTime") Date playTime);

    /**
     * 用户播放记录统计表自增（user_id,music_id 唯一，播放一次 +1，同时刷新 last_play_time / update_time）
     */
    Long incrementMusicUserPlayStat(String userId, int musicId, Date playTime);

    /**
     * 歌曲播放记录统计表自增（music_id 唯一，播放一次 +1，同时刷新 last_play_time / update_time）
     */
    Long incrementMusicPlayStat(int musicId, Date playTime);

    /**
     * 类别播放统计表自增（category_id 唯一，播放一次 +1）；仅前端传了 categoryId 才调用
     */
    Long incrementCategoryPlayStat(int categoryId, Date playTime);

    /**
     * 用户×类别播放统计表自增（(user_id, category_id) 唯一，播放一次 +1）；仅前端传了 categoryId 才调用
     */
    Long incrementMusicUserCategoryPlayStat(String userId, int categoryId, Date playTime);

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

    /** 猜你喜欢（播放热度榜）：music_play_stat 取 musicId 关联 music 表，按 play_count 降序分页 */
    List<MusicEntity> getRecommendMusic(@Param("userId") String userId, @Param("start") int start, @Param("pageSize") int pageSize);

    /** 猜你喜欢总数（与列表同一套 JOIN） */
    Long getRecommendMusicTotal();

    /** 按 id 查歌曲详情（含当前用户点赞状态，返回完整播放地址字段，服务层再按会员身份掩码） */
    MusicEntity getMusicDetail(@Param("musicId") int musicId, @Param("userId") String userId);

    /** 查用户的会员记录（user_vip，一人一条；没有记录返回 null） */
    UserVipEntity getUserVip(@Param("userId") String userId);

    /** 批量查用户已购买的单曲 id（user_music_purchase，单曲购买永久有效；掩码时已购的歌也放行） */
    List<Integer> selectPurchasedMusicIds(@Param("userId") String userId, @Param("musicIds") List<Integer> musicIds);
}