package com.player.music.entity;

import lombok.Data;

/**
 * 智能搜索 SQL 缓存（表 music_search_sql）。
 * <p>
 * 同一个 keyword 只让大模型生成一次 SQL，分页时按 keyword 复用；
 * 查询/复用一律带 user_id，避免跨用户复用别人生成的 SQL。
 */
@Data
public class MusicSearchSqlEntity {

    /** 主键 */
    private Integer id;

    /** 用户ID（与 keyword 一起唯一） */
    private String userId;

    /** 搜索关键词：命中后直接复用其 sqlCondition，分页只在外层加 LIMIT */
    private String keyword;

    /** 生成 SQL 使用的大模型ID */
    private String modelId;

    /** 大模型生成的 WHERE 条件（执行时由 Mapper XML 拼装） */
    private String sqlCondition;

    /** 写缓存时拼装出的完整 SQL（SELECT/JOIN/WHERE/ORDER，不含 LIMIT，分页由服务端追加） */
    private String fullSql;

    /** 大模型提取的关键词 */
    private String searchKeyword;

    /** 大模型判定的搜索类型 */
    private String searchType;

    /** 大模型给出的意图说明 */
    private String explanation;

    /** 创建时间 */
    private String createTime;

    /** 更新时间 */
    private String updateTime;
}
