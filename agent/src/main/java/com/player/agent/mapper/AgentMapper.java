package com.player.agent.mapper;

import com.player.agent.uitls.AgentSqlProvider;
import com.player.common.entity.ChatEntity;
import com.player.common.entity.ChatModelEntity;
import com.player.common.entity.MusicEntity;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
@Mapper
public interface AgentMapper {
    void saveChat(ChatEntity chatEntity);

    /** 会话列表（按 chat_id 分组，每个会话一条：标题 / 最后提问 / 最后对话时间 / 轮次数；只查 tenant_id='music'） */
    List<Map<String, Object>> getChatSessionList(@Param("userId") String userId, @Param("start") int start, @Param("limit") int limit);

    /** 会话总数（按 chat_id 去重，total 是会话数不是消息条数） */
    Long getChatSessionCount(@Param("userId") String userId);

    /** 某个会话的多轮对话（按时间正序分页） */
    List<ChatEntity> getChatHistoryDetail(@Param("userId") String userId, @Param("chatId") String chatId,
                                          @Param("start") int start, @Param("limit") int limit);

    /** 某个会话的轮次数 */
    Long getChatHistoryDetailTotal(@Param("userId") String userId, @Param("chatId") String chatId);

    List<ChatModelEntity> getModelList();

    List<MusicEntity> selectMusicList(String author);

    ChatModelEntity getModelById(String modelId);

    // 新增：执行动态SQL查询
    @Select("${sql}")
    List<Map<String, Object>> executeDynamicQuery(@Param("sql") String sql);

    // 新增：安全的SQL查询方法，只允许SELECT
    @SelectProvider(type = AgentSqlProvider.class, method = "buildSafeQuery")
    List<Map<String, Object>> safeQuery(@Param("conditions") Map<String, Object> conditions);

    // ==================== agent 工具（收藏夹 / 音乐圈）====================
    /** 按「用户 + 收藏夹名称」查收藏夹 id（用户只知道名称，id 由服务端解析） */
    Long getFavoriteDirectoryIdByName(@Param("userId") String userId, @Param("name") String name);

    int insertFavoriteDirectory(@Param("name") String name, @Param("userId") String userId);

    int deleteFavoriteDirectoryByName(@Param("userId") String userId, @Param("name") String name);

    int updateFavoriteDirectoryName(@Param("userId") String userId,
                                    @Param("oldName") String oldName,
                                    @Param("newName") String newName);

    /** 收藏夹里现有多少首歌（删除时用于提示） */
    Long countFavoriteListRows(@Param("favoriteId") Long favoriteId);

    /** 该歌曲是否已在收藏夹里（music_favorite_list 无唯一约束，显式判重） */
    Long countFavoriteListItem(@Param("favoriteId") Long favoriteId, @Param("musicId") Long musicId);

    int insertFavoriteListItem(@Param("musicId") Long musicId, @Param("favoriteId") Long favoriteId);

    /** 按名称条件解析歌曲（供收藏/分享工具把「歌名/歌手」换成 music_id） */
    List<Map<String, Object>> selectMusicByNames(@Param("songName") String songName,
                                                 @Param("authorName") String authorName,
                                                 @Param("albumName") String albumName,
                                                 @Param("limit") int limit);

    List<Map<String, Object>> selectMusicByIds(@Param("musicIds") List<Long> musicIds, @Param("limit") int limit);

    /**
     * 关键词查歌（ReAct 工具 queryMusic 用）：歌名 / 歌手 / 专辑 / 标签 / 分类 任一模糊命中
     */
    List<Map<String, Object>> searchMusicByKeyword(@Param("keyword") String keyword, @Param("limit") int limit);

    /** 当前用户是否是有效会员（user_vip：is_forever=1 或 expire_time &gt; now()）返回 1/0 */
    int isVipUser(@Param("userId") String userId);

    /** 用户是否已有待支付会员订单（vip_order.pay_status = 0）：有则返回 orderNo/packageName/price，没有返回 null */
    Map<String, Object> selectPendingVipOrder(@Param("userId") String userId);

    /** 发音乐圈（写 circle 表，type=MUSIC，relation_id = music.id） */
    int insertCircle(@Param("content") String content,
                     @Param("relationId") Long relationId,
                     @Param("userId") String userId,
                     @Param("permission") int permission);
}