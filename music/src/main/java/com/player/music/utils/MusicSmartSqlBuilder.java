package com.player.music.utils;

import java.util.List;

/**
 * 智能搜索「完整 SQL」拼装（用于写入 music_search_sql.full_sql，便于在库里直接查看最终语句）。
 * <p>
 * 注意：这份文本只是**快照**，真正执行用的是
 * {@code MusicMapper.xml} 里的 searchMusicByCondition / searchMusicByConditionCount
 * （用 ${sqlCondition} + #{start}/#{pageSize}）。两者的 SELECT/JOIN/WHERE/ORDER 结构必须保持一致，
 * 改 XML 时记得同步这里。分页时 LIMIT 由服务端追加，所以这里不带 LIMIT。
 * <p>
 * 与 FastAPI 项目 common/services/music_sql_builder.py 的 build_music_base_sql 对应。
 */
public final class MusicSmartSqlBuilder {

    private MusicSmartSqlBuilder() {
    }

    /**
     * 完整 SQL（SELECT + JOIN + WHERE + ORDER BY，**不含 LIMIT**）。
     *
     * @param condition 大模型生成的 WHERE 条件（含 :keyword / :user_id 占位符），为空时用 1=1
     */
    public static String baseSql(String condition) {
        String where = (condition == null || condition.trim().isEmpty()) ? "1=1" : condition.trim();
        return String.join("\n", List.of(
                "SELECT DISTINCT music.id AS id, IFNULL(ps.play_count, 0) AS play_count,",
                "       music.create_time AS create_time",
                "FROM music",
                "LEFT JOIN music_like ml ON ml.music_id = music.id AND ml.user_id = :user_id",
                "LEFT JOIN music_favorite_list mfl ON mfl.music_id = music.id",
                "LEFT JOIN music_favorite_directory mfd ON mfd.id = mfl.favorite_id AND mfd.user_id = :user_id",
                "LEFT JOIN music_play_stat ps ON ps.music_id = music.id",
                "WHERE " + where,
                "ORDER BY IFNULL(ps.play_count, 0) DESC, music.create_time ASC, music.id ASC"
        ));
    }
}
