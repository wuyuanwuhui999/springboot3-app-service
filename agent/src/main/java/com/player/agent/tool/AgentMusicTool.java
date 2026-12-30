package com.player.agent.tool;

import com.player.agent.mapper.AgentMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.*;

/**
 * 音乐工具（ReAct 原生 tool calling 用）：每次请求 new 一个，userId 由服务端绑定（不让模型传）。
 *
 * <p>与 FastAPI 侧 agent/tools/music_tool.py 的 build_music_tools 一一对应（工具名 / 参数语义一致）：
 * <ul>
 *   <li>queryMusic(keyword, limit)                     按关键词模糊查歌（歌名/歌手/专辑/标签/分类）</li>
 *   <li>createFavoriteDirectory(name)                  创建收藏夹</li>
 *   <li>addMusicToFavorite(favoriteName?, songName?, authorName?, albumName?, musicIds?)  把歌加进收藏夹</li>
 *   <li>deleteFavoriteDirectory(name)                  删除收藏夹（连歌一起删）</li>
 *   <li>renameFavoriteDirectory(oldName, newName)      重命名收藏夹</li>
 *   <li>shareMusicToCircle(songName?, authorName?, musicIds?, content?, permission?)       把歌分享到音乐圈</li>
 * </ul>
 *
 * <p>工具间数据传递（上一批歌曲 id / 上一步收藏夹名）记在 {@link AgentToolContext}，参数可省略，模型不用复述 id。
 * 会员相关工具（查套餐 / 下单 / 支付）在同包的 {@link AgentPayTool}。
 */
@Slf4j
public class AgentMusicTool {

    /** 一次操作最多涉及多少首歌 */
    public static final int MAX_SONGS = 50;

    private final String userId;
    private final AgentMapper agentMapper;
    private final AgentToolContext ctx;

    public AgentMusicTool(String userId, AgentMapper agentMapper, AgentToolContext ctx) {
        this.userId = userId;
        this.agentMapper = agentMapper;
        this.ctx = ctx;
    }

    // ==================== 查询 ====================

    @Tool(name = "queryMusic", description = "按关键词模糊查询歌曲（歌曲名 / 歌手名 / 专辑名 / 标签 / 分类），返回歌曲摘要；查询结果会记入上下文，后续可直接加入收藏夹")
    public String queryMusic(
            @ToolParam(description = "关键词：歌曲名 / 歌手名 / 专辑名 / 标签 / 分类名，例如 周杰伦、DJ、摇滚") String keyword,
            @ToolParam(description = "最多返回几首（默认 10，最大 20）", required = false) Integer limit
    ) {
        ctx.emit("正在调用工具：queryMusic（关键词 " + keyword + "）\n");
        try {
            if (keyword == null || keyword.trim().isEmpty()) {
                return "请告诉我要查询的关键词。";
            }
            int lim = (limit == null || limit < 1) ? 10 : Math.min(limit, 20);
            List<Map<String, Object>> rows = agentMapper.searchMusicByKeyword(keyword.trim(), lim);
            ctx.rememberMusic(rows);
            ctx.addExecutedTool();
            log.info("[agent-music-tool] queryMusic(keyword={}, limit={}) -> {} 首", keyword, lim, rows == null ? 0 : rows.size());
            String result = summary(rows);
            // 进度行只显示「找到 N 首歌」：歌曲清单由前端把 <music> 标签渲染成表格，避免重复
            ctx.emit("· queryMusic → " + (rows == null || rows.isEmpty()
                    ? "没有找到符合条件的歌曲"
                    : "找到 " + rows.size() + " 首歌（歌曲清单见下方表格）") + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-music-tool] queryMusic 失败", e);
            ctx.emit("· queryMusic → 失败：" + e.getMessage() + "\n");
            return "查询歌曲失败：" + e.getMessage();
        }
    }

    // ==================== 收藏夹 ====================

    @Tool(name = "createFavoriteDirectory", description = "创建收藏夹（已存在同名收藏夹会提示，不会重复创建）")
    public String createFavoriteDirectory(
            @ToolParam(description = "收藏夹名称") String name
    ) {
        String reply = delegate("createFavoriteDirectory", mapOf("name", name));
        if (reply != null && (reply.contains("已为你创建") || reply.contains("已经有一个"))) {
            ctx.setFavoriteName(name == null ? null : name.trim());
        }
        return reply;
    }

    @Tool(name = "addMusicToFavorite", description = "把歌曲加入收藏夹。收藏夹不存在会提示先创建；favoriteName / musicIds 可省略（服务端用上一步的收藏夹 / 查询结果）")
    public String addMusicToFavorite(
            @ToolParam(description = "收藏夹名称（可省略：用上一步创建/操作的收藏夹）", required = false) String favoriteName,
            @ToolParam(description = "歌曲名（可选，模糊匹配）", required = false) String songName,
            @ToolParam(description = "歌手名（可选，模糊匹配）", required = false) String authorName,
            @ToolParam(description = "专辑名（可选，模糊匹配）", required = false) String albumName,
            @ToolParam(description = "歌曲 id 数组（可省略：用上一步查询到的歌曲）", required = false) List<Long> musicIds
    ) {
        Map<String, Object> params = new LinkedHashMap<>();
        String favorite = (favoriteName != null && !favoriteName.trim().isEmpty())
                ? favoriteName.trim()
                : (ctx.getFavoriteName() == null ? null : ctx.getFavoriteName().trim());
        if (favorite != null && !favorite.isEmpty()) {
            params.put("favoriteName", favorite);
        }
        if (songName != null && !songName.trim().isEmpty()) {
            params.put("songName", songName.trim());
        }
        if (authorName != null && !authorName.trim().isEmpty()) {
            params.put("authorName", authorName.trim());
        }
        if (albumName != null && !albumName.trim().isEmpty()) {
            params.put("albumName", albumName.trim());
        }
        if (musicIds != null && !musicIds.isEmpty()) {
            params.put("musicIds", musicIds.size() > MAX_SONGS ? musicIds.subList(0, MAX_SONGS) : musicIds);
        } else if (songName == null && authorName == null && albumName == null && !ctx.getLastMusicIds().isEmpty()) {
            // 用户说「把这些歌加进去」：直接用上一步查询到的歌曲 id
            params.put("musicIds", ctx.getLastMusicIds().size() > MAX_SONGS ? ctx.getLastMusicIds().subList(0, MAX_SONGS) : ctx.getLastMusicIds());
        }
        return delegate("addMusicToFavorite", params);
    }

    @Tool(name = "deleteFavoriteDirectory", description = "删除收藏夹（连同收藏夹里的歌曲一起删除）")
    public String deleteFavoriteDirectory(
            @ToolParam(description = "要删除的收藏夹名称") String name
    ) {
        String reply = delegate("deleteFavoriteDirectory", mapOf("name", name));
        if (ctx.getFavoriteName() != null && name != null && ctx.getFavoriteName().equals(name.trim())) {
            ctx.setFavoriteName(null);
        }
        return reply;
    }

    @Tool(name = "renameFavoriteDirectory", description = "修改收藏夹名称")
    public String renameFavoriteDirectory(
            @ToolParam(description = "原收藏夹名称") String oldName,
            @ToolParam(description = "新收藏夹名称") String newName
    ) {
        String reply = delegate("renameFavoriteDirectory", mapOf("oldName", oldName, "newName", newName));
        if (ctx.getFavoriteName() != null && oldName != null && ctx.getFavoriteName().equals(oldName.trim()) && newName != null) {
            ctx.setFavoriteName(newName.trim());
        }
        return reply;
    }

    // ==================== 音乐圈 ====================

    @Tool(name = "shareMusicToCircle", description = "把歌曲分享到音乐圈（发一条音乐朋友圈）；musicIds 可省略（服务端用上一步查询结果）")
    public String shareMusicToCircle(
            @ToolParam(description = "歌曲名（可选，模糊匹配）", required = false) String songName,
            @ToolParam(description = "歌手名（可选，模糊匹配）", required = false) String authorName,
            @ToolParam(description = "歌曲 id 数组（可省略：用上一步查询到的歌曲）", required = false) List<Long> musicIds,
            @ToolParam(description = "分享文案（可选，不给则自动生成）", required = false) String content,
            @ToolParam(description = "可见权限：0 不公开 / 1 公开（默认 1）", required = false) Integer permission
    ) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("permission", permission == null ? 1 : permission);
        if (songName != null && !songName.trim().isEmpty()) {
            params.put("songName", songName.trim());
        }
        if (authorName != null && !authorName.trim().isEmpty()) {
            params.put("authorName", authorName.trim());
        }
        if (musicIds != null && !musicIds.isEmpty()) {
            params.put("musicIds", musicIds.size() > MAX_SONGS ? musicIds.subList(0, MAX_SONGS) : musicIds);
        } else if (songName == null && authorName == null && !ctx.getLastMusicIds().isEmpty()) {
            params.put("musicIds", ctx.getLastMusicIds().size() > MAX_SONGS ? ctx.getLastMusicIds().subList(0, MAX_SONGS) : ctx.getLastMusicIds());
        }
        if (content != null && !content.trim().isEmpty()) {
            params.put("content", content.trim());
        }
        return delegate("shareMusicToCircle", params);
    }

    private static String summary(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return "没有找到符合条件的歌曲。";
        }
        StringBuilder sb = new StringBuilder();
        int show = Math.min(rows.size(), 5);
        for (int i = 0; i < show; i++) {
            Map<String, Object> r = rows.get(i);
            if (i > 0) {
                sb.append("、");
            }
            sb.append(r.get("authorName") == null ? "" : r.get("authorName"))
                    .append("《").append(r.get("songName") == null ? "" : r.get("songName")).append("》");
        }
        String tail = rows.size() > show ? " 等 " + rows.size() + " 首" : "";
        return "找到 " + rows.size() + " 首歌：" + sb + tail + "（已记入上下文，可直接加入收藏夹）";
    }

    private static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }

    // ==================== 参数处理 ====================
    private static Object param(Map<String, Object> params, String... keys) {
        if (params == null) {
            return null;
        }
        for (String key : keys) {
            Object value = params.get(key);
            if (value == null) {
                continue;
            }
            if (value instanceof String && ((String) value).trim().isEmpty()) {
                continue;
            }
            if (value instanceof Collection && ((Collection<?>) value).isEmpty()) {
                continue;
            }
            return value;
        }
        return null;
    }

    private static String strParam(Map<String, Object> params, String... keys) {
        Object value = param(params, keys);
        return value == null ? null : String.valueOf(value).trim();
    }

    private static List<Long> musicIdParams(Map<String, Object> params) {
        Object raw = param(params, "musicIds", "music_ids", "ids", "id");
        List<Long> result = new ArrayList<>();
        if (raw == null) {
            return result;
        }
        if (raw instanceof Collection) {
            for (Object item : (Collection<?>) raw) {
                Long id = toLong(item);
                if (id != null) {
                    result.add(id);
                }
            }
        } else {
            Long id = toLong(raw);
            if (id != null) {
                result.add(id);
            }
        }
        return result;
    }

    private static Long toLong(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(value).trim().replace(".0", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ==================== 歌曲 / 收藏夹解析 ====================
    private Long directoryId(String userId, String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        return agentMapper.getFavoriteDirectoryIdByName(userId, name.trim());
    }

    /** 按 id 或名称条件找歌曲：优先 musicIds，其次 songName/authorName/albumName 模糊匹配 */
    private List<Map<String, Object>> findMusic(Map<String, Object> params, int limit) {
        List<Long> ids = musicIdParams(params);
        if (!ids.isEmpty()) {
            return agentMapper.selectMusicByIds(ids, Math.min(limit, ids.size()));
        }
        String songName = strParam(params, "songName", "song_name", "song");
        String authorName = strParam(params, "authorName", "author_name", "author", "singer");
        String albumName = strParam(params, "albumName", "album_name", "album");
        if (songName == null && authorName == null && albumName == null) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> rows = agentMapper.selectMusicByNames(songName, authorName, albumName, limit);
        return rows == null ? Collections.emptyList() : rows;
    }

    private static String describeSongs(List<Map<String, Object>> songs, int maxShow) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(maxShow, songs.size()); i++) {
            Map<String, Object> song = songs.get(i);
            if (i > 0) {
                sb.append("、");
            }
            sb.append(song.get("authorName") == null ? "" : song.get("authorName"))
                    .append("《").append(song.get("songName") == null ? "" : song.get("songName")).append("》");
        }
        if (songs.size() > maxShow) {
            sb.append(" 等 ").append(songs.size()).append(" 首");
        }
        return sb.toString();
    }

    // ==================== 旧参数化实现（本类 @Tool 方法 / 旧两阶段判定都走这里） ====================
    private String createFavoriteDirectoryByParams(String userId, Map<String, Object> params) {
        String name = strParam(params, "name", "favoriteName", "favorite_name", "directoryName");
        if (name == null) {
            return "请告诉我要创建的收藏夹名称。";
        }
        if (directoryId(userId, name) != null) {
            return "你已经有一个叫「" + name + "」的收藏夹了，不需要重复创建。";
        }
        agentMapper.insertFavoriteDirectory(name, userId);
        log.info("[AgentMusicTool] 创建收藏夹成功: userId={}, name={}", userId, name);
        return "已为你创建收藏夹「" + name + "」。";
    }

    private String deleteFavoriteDirectoryByParams(String userId, Map<String, Object> params) {
        String name = strParam(params, "name", "favoriteName", "favorite_name", "directoryName");
        if (name == null) {
            return "请告诉我要删除的收藏夹名称。";
        }
        Long favoriteId = directoryId(userId, name);
        if (favoriteId == null) {
            return "没有找到名为「" + name + "」的收藏夹。";
        }
        Long rows = agentMapper.countFavoriteListRows(favoriteId);
        agentMapper.deleteFavoriteDirectoryByName(userId, name);
        log.info("[AgentMusicTool] 删除收藏夹成功: userId={}, name={}, 关联歌曲={}", userId, name, rows);
        return "已删除收藏夹「" + name + "」，连同其中的 " + (rows == null ? 0 : rows) + " 首歌曲。";
    }

    private String renameFavoriteDirectoryByParams(String userId, Map<String, Object> params) {
        String oldName = strParam(params, "oldName", "old_name", "name", "favoriteName");
        String newName = strParam(params, "newName", "new_name", "toName", "targetName");
        if (oldName == null || newName == null) {
            return "请告诉我原收藏夹名称和要改成的新名称。";
        }
        if (directoryId(userId, oldName) == null) {
            return "没有找到名为「" + oldName + "」的收藏夹。";
        }
        if (directoryId(userId, newName) != null) {
            return "你已经有一个叫「" + newName + "」的收藏夹了，换一个名称吧。";
        }
        agentMapper.updateFavoriteDirectoryName(userId, oldName, newName);
        log.info("[AgentMusicTool] 重命名收藏夹成功: userId={}, {} -> {}", userId, oldName, newName);
        return "已把收藏夹「" + oldName + "」重命名为「" + newName + "」。";
    }

    private String addMusicToFavoriteByParams(String userId, Map<String, Object> params) {
        String favoriteName = strParam(params, "favoriteName", "favorite_name", "directoryName", "name");
        if (favoriteName == null) {
            return "请告诉我要添加到哪个收藏夹。";
        }
        Long favoriteId = directoryId(userId, favoriteName);
        if (favoriteId == null) {
            return "没有找到名为「" + favoriteName + "」的收藏夹，你可以先让我创建它。";
        }
        List<Map<String, Object>> songs = findMusic(params, MAX_SONGS);
        if (songs.isEmpty()) {
            return "没有找到符合条件「" + favoriteName + "」要收藏的歌曲，请告诉我歌曲名或歌手名。";
        }
        int added = 0;
        for (Map<String, Object> song : songs) {
            Long musicId = toLong(song.get("id"));
            if (musicId == null) {
                continue;
            }
            Long exists = agentMapper.countFavoriteListItem(favoriteId, musicId);
            if (exists != null && exists > 0) {
                continue;
            }
            agentMapper.insertFavoriteListItem(musicId, favoriteId);
            added++;
        }
        log.info("[AgentMusicTool] 添加收藏成功: userId={}, favorite={}, 新增={}/{}", userId, favoriteName, added, songs.size());
        if (added == 0) {
            return "这些歌曲都已经在收藏夹「" + favoriteName + "」里了。";
        }
        return "已把 " + describeSongs(songs, 3) + " 添加到收藏夹「" + favoriteName + "」（新增 " + added + " 首）。";
    }

    private String shareMusicToCircleByParams(String userId, Map<String, Object> params) {
        List<Map<String, Object>> songs = findMusic(params, 3);
        if (songs.isEmpty()) {
            return "请告诉我要分享到音乐圈的歌曲（可以说歌名、歌手，或直接说“这首歌”）。";
        }
        Map<String, Object> song = songs.get(0);
        String content = strParam(params, "content", "text", "message");
        if (content == null) {
            content = "分享歌曲：" + (song.get("authorName") == null ? "" : song.get("authorName"))
                    + " - 《" + (song.get("songName") == null ? "" : song.get("songName")) + "》";
        }
        int permission = 1;
        Object permissionParam = param(params, "permission");
        if (permissionParam != null) {
            try {
                permission = Integer.parseInt(String.valueOf(permissionParam).trim());
            } catch (NumberFormatException ignored) {
                permission = 1;
            }
        }
        Long musicId = toLong(song.get("id"));
        agentMapper.insertCircle(content, musicId, userId, permission);
        log.info("[AgentMusicTool] 分享音乐圈成功: userId={}, musicId={}, content={}", userId, musicId, content);
        return "已把《" + (song.get("songName") == null ? "" : song.get("songName")) + "》分享到音乐圈啦：" + content;
    }

    /** @Tool 方法委托到参数化实现（同一份实现，话术与幂等判重一致） */
    private String delegate(String toolName, Map<String, Object> params) {
        ctx.emit("正在调用工具：" + toolName + "\n");
        try {
            Map<String, Object> safeParams = params == null ? Collections.emptyMap() : params;
            String reply;
            switch (toolName) {
                case "addMusicToFavorite":
                    reply = addMusicToFavoriteByParams(userId, safeParams);
                    break;
                case "createFavoriteDirectory":
                    reply = createFavoriteDirectoryByParams(userId, safeParams);
                    break;
                case "deleteFavoriteDirectory":
                    reply = deleteFavoriteDirectoryByParams(userId, safeParams);
                    break;
                case "renameFavoriteDirectory":
                    reply = renameFavoriteDirectoryByParams(userId, safeParams);
                    break;
                case "shareMusicToCircle":
                    reply = shareMusicToCircleByParams(userId, safeParams);
                    break;
                default:
                    reply = null;
            }
            ctx.addExecutedTool();
            if (reply == null) {
                ctx.emit("· " + toolName + " → 操作没有成功\n");
                return "抱歉，操作没有成功。";
            }
            log.info("[agent-music-tool] {} params={} -> {}", toolName, safeParams, reply);
            ctx.emit("· " + toolName + " → " + AgentToolContext.clip(reply, 200) + "\n");
            return reply;
        } catch (Exception e) {
            log.error("[agent-music-tool] {} 执行失败", toolName, e);
            ctx.emit("· " + toolName + " → 执行失败：" + e.getMessage() + "\n");
            return "抱歉，操作没有成功：" + e.getMessage();
        }
    }
}
