package com.player.music.service;

import com.player.common.entity.ResultEntity;
import com.player.music.entity.MusicFavoriteDirectoryEntity;
import com.player.music.entity.MusicFavoriteEntity;
import com.player.music.entity.MusicRecordEntity;
import com.player.music.entity.MusicRecordDurationEntity;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

public interface IMusicService {
    ResultEntity getKeywordMusic(String userId);

    ResultEntity getMusicDetail(int musicId, String userId);





    ResultEntity getMusicCategory();

    ResultEntity getMusicListByCategoryId(int categoryId, int pageNum, int pageSize, boolean isRedis, String token);

    ResultEntity getMusicAuthorListByCategoryId(String userId,int categoryId, int pageNum, int pageSize);

    ResultEntity getMusicAuthorByAuthorId(String userId, String authorId);

    ResultEntity getMusicListByAuthorId(String token, String authorId,String authorName, int pageNum, int pageSize);

    ResultEntity getFavoriteAuthor(String token,int pageNum, int pageSize);

    ResultEntity insertFavoriteAuthor(String token,int authorId);

    ResultEntity deleteFavoriteAuthor(String token,int authorId);

    ResultEntity getMusicRecord(String token, Date startDate, Date endDate, int pageNum, int pageSize);

    @Transactional
    ResultEntity insertMusicRecord(String token, MusicRecordEntity myMusicRecordEntity);

    // 上报播放时长（播完 / 切歌 / 退出 App 时调用）
    @Transactional
    ResultEntity updateMusicRecordPlayDuration(String token, MusicRecordDurationEntity durationEntity);

    @Transactional
    ResultEntity insertMusicLike(String token,int musicId);

    @Transactional
    ResultEntity deleteMusicLike(String token,int id);

    ResultEntity getMusicLike(String token, int pageNum, int pageSize);

    ResultEntity searchMusic(String token,String keyword, int pageNum, int pageSize);

    /**
     * 搜索音乐（支持普通模式和大模型智能模式）。
     *
     * @param searchMode normal（默认，原逻辑）/ smart（大模型智能搜索，失败自动降级 normal）
     * @param modelId    智能模式必填，chat_model 表里的模型ID（SQL 按 keyword 缓存在 music_search_sql）
     */
    ResultEntity searchMusic(String userId, String keyword, int pageNum, int pageSize,
                             String searchMode, String modelId);

    ResultEntity queryMusic(String songName,String authorName,String albumName,String language,Date publishStart,String label,int pageNum,int pageSize,String userId);

    ResultEntity getMusicAuthorCategory();

    ResultEntity getFavoriteDirectory(String token,Long musicId);

    ResultEntity getMusicListByFavoriteId(String userId,Long favoriteId,int pageNum,int pageSize);

    @Transactional
    ResultEntity insertFavoriteDirectory(String token, MusicFavoriteDirectoryEntity favoriteDirectoryEntity);

    @Transactional
    ResultEntity deleteFavoriteDirectory(String token, Long favoriteId);

    @Transactional
    ResultEntity updateFavoriteDirectory(String token, Long favoriteId,String name);

    @Transactional
    ResultEntity insertMusicFavorite(String token,Long musicId, List<MusicFavoriteEntity> myMusicFavoriteEntityList);

    ResultEntity isMusicFavorite(String token, Long musicId);

    ResultEntity getRecommendMusic(int pageNum, int pageSize, String userId);

}
