package com.player.agent.tool;

import com.player.agent.mapper.AgentMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * ReAct（多工具链式调用）用的原生工具集：每次请求 new 一个，userId 由服务端绑定（不让大模型传）。
 *
 * <p>与 FastAPI 侧 agent/graph/react_agent.py 的 build_music_tools 一一对应（工具名 / 参数语义一致）：
 * <ul>
 *   <li>queryMusic(keyword, limit)                     按关键词模糊查歌（歌名/歌手/专辑/标签/分类）</li>
 *   <li>createFavoriteDirectory(name)                  创建收藏夹</li>
 *   <li>addMusicToFavorite(favoriteName?, songName?, authorName?, albumName?, musicIds?)  把歌加进收藏夹</li>
 *   <li>deleteFavoriteDirectory(name)                  删除收藏夹（连歌一起删）</li>
 *   <li>renameFavoriteDirectory(oldName, newName)      重命名收藏夹</li>
 *   <li>shareMusicToCircle(songName?, authorName?, musicIds?, content?, permission?)       把歌分享到音乐圈</li>
 * </ul>
 *
 * <p>工具间数据传递：本对象记住上一次查询到的歌曲 id（lastMusicIds）和上一次创建/操作的收藏夹名（lastFavoriteName），
 * addMusicToFavorite / shareMusicToCircle 省略 musicIds、favoriteName 时自动补上——避免让模型复述一大堆 id。
 *
 * <p>真正的执行都委托给 {@link AgentMusicTool#execute(String, String, Map)}（与旧的「工具选择」路径同一份实现），
 * 所以幂等判重、提示话术完全一致。
 */
@Slf4j
public class AgentNativeTools {

    /** 一次操作最多涉及多少首歌 */
    private static final int MAX_SONGS = 50;

    private final String userId;
    private final AgentMapper agentMapper;
    private final AgentMusicTool agentMusicTool;

    /** 上一步查询到的歌曲 id（工具间数据传递） */
    private final List<Long> lastMusicIds = new ArrayList<>();
    /** 上一步查询到的歌曲行（供 AgentUtils 拼 <music> 标签，字段与 buildMusicTag 读取的一致） */
    private final List<Map<String, Object>> lastMusicRows = new ArrayList<>();
    /** 上一步创建/操作的收藏夹名（工具间数据传递） */
    private String lastFavoriteName;

    /** 进度输出（流式反馈用，可为 null）：每步工具调用前/后各吐一句 */
    private final Consumer<String> progress;
    /** 实际执行过的工具次数（异常时的兜底判断用：执行过写操作就不能再走旧路径重复执行） */
    private int executedTools = 0;

    public AgentNativeTools(String userId, AgentMapper agentMapper, AgentMusicTool agentMusicTool) {
        this(userId, agentMapper, agentMusicTool, null, null);
    }

    public AgentNativeTools(String userId, AgentMapper agentMapper, AgentMusicTool agentMusicTool,
                            Map<String, Object> initialContext, Consumer<String> progress) {
        this.userId = userId;
        this.agentMapper = agentMapper;
        this.agentMusicTool = agentMusicTool;
        this.progress = progress;
        // 跨轮次上下文：上一轮查过的歌 / 操作过的收藏夹（「把刚才那些歌加到 xx 收藏夹」靠它）
        if (initialContext != null) {
            Object ids = initialContext.get("last_music_ids");
            if (ids instanceof List<?> list) {
                for (Object id : list) {
                    if (id instanceof Number) {
                        lastMusicIds.add(((Number) id).longValue());
                    } else if (id != null) {
                        try {
                            lastMusicIds.add(Long.parseLong(String.valueOf(id)));
                        } catch (NumberFormatException ignore) {
                            // 忽略脏数据
                        }
                    }
                }
            }
            Object favorite = initialContext.get("last_favorite_name");
            if (favorite != null && !String.valueOf(favorite).trim().isEmpty()) {
                lastFavoriteName = String.valueOf(favorite).trim();
            }
        }
    }

    /** 本轮实际执行过的工具次数 */
    public int getExecutedToolCount() {
        return executedTools;
    }

    /** 上一轮/本轮最后的歌曲 id（写回 MongoDB 用） */
    public List<Long> getLastMusicIds() {
        return new ArrayList<>(lastMusicIds);
    }

    /** 上一轮/本轮最后的收藏夹名（写回 MongoDB 用） */
    public String getFavoriteName() {
        return lastFavoriteName;
    }

    private void emit(String message) {
        if (progress != null && message != null && !message.isEmpty()) {
            try {
                progress.accept(message);
            } catch (Exception e) {
                log.warn("[agent-native] 进度输出失败: {}", e.getMessage());
            }
        }
    }

    private static String clip(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    // ==================== 查询 ====================

    @Tool(name = "queryMusic", description = "按关键词模糊查询歌曲（歌曲名 / 歌手名 / 专辑名 / 标签 / 分类），返回歌曲摘要；查询结果会记入上下文，后续可直接加入收藏夹")
    public String queryMusic(
            @ToolParam(description = "关键词：歌曲名 / 歌手名 / 专辑名 / 标签 / 分类名，例如 周杰伦、DJ、摇滚") String keyword,
            @ToolParam(description = "最多返回几首（默认 10，最大 20）", required = false) Integer limit
    ) {
        emit("正在调用工具：queryMusic（关键词 " + keyword + "）\n");
        try {
            if (keyword == null || keyword.trim().isEmpty()) {
                return "请告诉我要查询的关键词。";
            }
            int lim = (limit == null || limit < 1) ? 10 : Math.min(limit, 20);
            List<Map<String, Object>> rows = agentMapper.searchMusicByKeyword(keyword.trim(), lim);
            rememberMusic(rows);
            executedTools++;
            log.info("[agent-native] queryMusic(keyword={}, limit={}) -> {} 首", keyword, lim, rows == null ? 0 : rows.size());
            String result = summary(rows);
            emit("· queryMusic → " + clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-native] queryMusic 失败", e);
            emit("· queryMusic → 失败：" + e.getMessage() + "\n");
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
            lastFavoriteName = name == null ? null : name.trim();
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
                : (lastFavoriteName == null ? null : lastFavoriteName.trim());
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
        } else if (songName == null && authorName == null && albumName == null && !lastMusicIds.isEmpty()) {
            // 用户说「把这些歌加进去」：直接用上一步查询到的歌曲 id
            params.put("musicIds", lastMusicIds.size() > MAX_SONGS ? lastMusicIds.subList(0, MAX_SONGS) : lastMusicIds);
        }
        return delegate("addMusicToFavorite", params);
    }

    @Tool(name = "deleteFavoriteDirectory", description = "删除收藏夹（连同收藏夹里的歌曲一起删除）")
    public String deleteFavoriteDirectory(
            @ToolParam(description = "要删除的收藏夹名称") String name
    ) {
        String reply = delegate("deleteFavoriteDirectory", mapOf("name", name));
        if (lastFavoriteName != null && name != null && lastFavoriteName.equals(name.trim())) {
            lastFavoriteName = null;
        }
        return reply;
    }

    @Tool(name = "renameFavoriteDirectory", description = "修改收藏夹名称")
    public String renameFavoriteDirectory(
            @ToolParam(description = "原收藏夹名称") String oldName,
            @ToolParam(description = "新收藏夹名称") String newName
    ) {
        String reply = delegate("renameFavoriteDirectory", mapOf("oldName", oldName, "newName", newName));
        if (lastFavoriteName != null && oldName != null && lastFavoriteName.equals(oldName.trim()) && newName != null) {
            lastFavoriteName = newName.trim();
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
        } else if (songName == null && authorName == null && !lastMusicIds.isEmpty()) {
            params.put("musicIds", lastMusicIds.size() > MAX_SONGS ? lastMusicIds.subList(0, MAX_SONGS) : lastMusicIds);
        }
        if (content != null && !content.trim().isEmpty()) {
            params.put("content", content.trim());
        }
        return delegate("shareMusicToCircle", params);
    }

    // ==================== 内部工具方法 ====================

    /** 委托给 AgentMusicTool 执行（同一份实现，话术与幂等判重一致） */
    private String delegate(String toolName, Map<String, Object> params) {
        emit("正在调用工具：" + toolName + "\n");
        try {
            String reply = agentMusicTool.execute(userId, toolName, params);
            executedTools++;
            if (reply == null) {
                emit("· " + toolName + " → 操作没有成功\n");
                return "抱歉，操作没有成功。";
            }
            log.info("[agent-native] {} params={} -> {}", toolName, params, reply);
            emit("· " + toolName + " → " + clip(reply, 200) + "\n");
            return reply;
        } catch (Exception e) {
            log.error("[agent-native] {} 执行失败", toolName, e);
            emit("· " + toolName + " → 执行失败：" + e.getMessage() + "\n");
            return "抱歉，操作没有成功：" + e.getMessage();
        }
    }

    /** 上一次查询到的歌曲行（AgentUtils 用它拼 <music> 标签；没查询过返回空列表） */
    public List<Map<String, Object>> getLastMusicRows() {
        return lastMusicRows;
    }

    private void rememberMusic(List<Map<String, Object>> rows) {
        lastMusicIds.clear();
        lastMusicRows.clear();
        if (rows == null) {
            return;
        }
        lastMusicRows.addAll(rows);
        for (Map<String, Object> row : rows) {
            Object id = row.get("id");
            if (id instanceof Number) {
                lastMusicIds.add(((Number) id).longValue());
            }
        }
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
}
