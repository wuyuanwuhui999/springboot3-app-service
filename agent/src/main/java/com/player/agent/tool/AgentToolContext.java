package com.player.agent.tool;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * ReAct 工具上下文（一次请求一个）：工具间数据传递 + 跨轮次持久化 + 进度回调 + 执行计数。
 *
 * <p>与 FastAPI 侧 agent/graph/react_context.py 的 ReActContext 一一对应，字段名保持一致：
 * <ul>
 *   <li>last_music_ids      上一步查询到的歌曲 id（addMusicToFavorite / shareMusicToCircle 可省略 musicIds）</li>
 *   <li>last_favorite_name  上一步创建/操作的收藏夹名（addMusicToFavorite 可省略 favoriteName）</li>
 *   <li>pending_vip_order   待用户确认的会员套餐下单（5 分钟有效）</li>
 *   <li>pending_vip_pay     待用户确认的会员套餐支付（5 分钟有效）</li>
 *   <li>last_vip_order      刚创建/待支付的会员套餐订单</li>
 *   <li>pending_music_order 待用户确认的单曲下单（5 分钟有效）</li>
 *   <li>pending_music_pay   待用户确认的单曲支付（5 分钟有效）</li>
 *   <li>last_music_order    刚创建/待支付的单曲订单</li>
 * </ul>
 *
 * <p>音乐工具（{@link AgentMusicTool}）与会员工具（{@link AgentPayTool}）共用同一个上下文实例。
 */
@Slf4j
public class AgentToolContext {

    private final String userId;
    /** 进度输出（流式反馈用，可为 null）：每步工具调用前/后各吐一句 */
    private final Consumer<String> progress;

    /** 上一步查询到的歌曲 id（工具间数据传递） */
    private final List<Long> lastMusicIds = new ArrayList<>();
    /** 上一步查询到的歌曲行（供 AgentUtils 拼 <music> 标签，字段与 buildMusicTag 读取的一致） */
    private final List<Map<String, Object>> lastMusicRows = new ArrayList<>();
    /** 上一步创建/操作的收藏夹名（工具间数据传递） */
    private String lastFavoriteName;

    /** 会员购买：待用户确认的下单 / 待确认的支付 / 刚创建的订单（跨轮次持久化，与 FastAPI 同名字段） */
    private Map<String, Object> pendingVipOrder;
    private Map<String, Object> pendingVipPay;
    private Map<String, Object> lastVipOrder;

    /** 单曲购买：待用户确认的下单 / 待确认的支付 / 刚创建的单曲订单（跨轮次持久化，与 FastAPI 同名字段） */
    private Map<String, Object> pendingMusicOrder;
    private Map<String, Object> pendingMusicPay;
    private Map<String, Object> lastMusicOrder;

    /** 实际执行过的工具次数（异常时的兜底判断用：执行过写操作就不能再走旧路径重复执行） */
    private int executedTools = 0;

    /**
     * @param userId         当前用户（服务端绑定，工具参数里不让模型传）
     * @param initialContext 上一轮持久化的上下文（MongoDB，可为 null）
     * @param progress       进度输出回调（可为 null）
     */
    public AgentToolContext(String userId, Map<String, Object> initialContext, Consumer<String> progress) {
        this.userId = userId;
        this.progress = progress;
        if (initialContext == null) {
            return;
        }
        // 跨轮次上下文：上一轮查过的歌 / 操作过的收藏夹（「把刚才那些歌加到 xx 收藏夹」靠它）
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
        // 会员购买上下文：待确认下单 / 待确认支付 / 刚创建的订单
        this.pendingVipOrder = asMap(initialContext.get("pending_vip_order"));
        this.pendingVipPay = asMap(initialContext.get("pending_vip_pay"));
        this.lastVipOrder = asMap(initialContext.get("last_vip_order"));
        // 单曲购买上下文：待确认下单 / 待确认支付 / 刚创建的单曲订单
        this.pendingMusicOrder = asMap(initialContext.get("pending_music_order"));
        this.pendingMusicPay = asMap(initialContext.get("pending_music_pay"));
        this.lastMusicOrder = asMap(initialContext.get("last_music_order"));
    }

    /** Mongo 返回的嵌套文档（Document/Map）统一转成 Map（没有则 null） */
    public static Map<String, Object> asMap(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                result.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return result.isEmpty() ? null : result;
        }
        return null;
    }

    public String getUserId() {
        return userId;
    }

    /** 本轮实际执行过的工具次数 */
    public int getExecutedToolCount() {
        return executedTools;
    }

    public void addExecutedTool() {
        executedTools++;
    }

    /** 上一轮/本轮最后的歌曲 id（写回 MongoDB 用） */
    public List<Long> getLastMusicIds() {
        return new ArrayList<>(lastMusicIds);
    }

    /** 上一轮/本轮最后的歌曲行（AgentUtils 用它拼 <music> 标签；没查询过返回空列表） */
    public List<Map<String, Object>> getLastMusicRows() {
        return lastMusicRows;
    }

    /** 记下本步查询到的歌曲（供后续工具省略 musicIds 使用，也用于 <music> 标签） */
    public void rememberMusic(List<Map<String, Object>> rows) {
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

    public String getFavoriteName() {
        return lastFavoriteName;
    }

    public void setFavoriteName(String name) {
        this.lastFavoriteName = (name == null || name.trim().isEmpty()) ? null : name.trim();
    }

    public Map<String, Object> getPendingVipOrder() {
        return pendingVipOrder;
    }

    public void setPendingVipOrder(Map<String, Object> pendingVipOrder) {
        this.pendingVipOrder = pendingVipOrder;
    }

    public Map<String, Object> getPendingVipPay() {
        return pendingVipPay;
    }

    public void setPendingVipPay(Map<String, Object> pendingVipPay) {
        this.pendingVipPay = pendingVipPay;
    }

    public Map<String, Object> getLastVipOrder() {
        return lastVipOrder;
    }

    public void setLastVipOrder(Map<String, Object> lastVipOrder) {
        this.lastVipOrder = lastVipOrder;
    }

    public Map<String, Object> getPendingMusicOrder() {
        return pendingMusicOrder;
    }

    public void setPendingMusicOrder(Map<String, Object> pendingMusicOrder) {
        this.pendingMusicOrder = pendingMusicOrder;
    }

    public Map<String, Object> getPendingMusicPay() {
        return pendingMusicPay;
    }

    public void setPendingMusicPay(Map<String, Object> pendingMusicPay) {
        this.pendingMusicPay = pendingMusicPay;
    }

    public Map<String, Object> getLastMusicOrder() {
        return lastMusicOrder;
    }

    public void setLastMusicOrder(Map<String, Object> lastMusicOrder) {
        this.lastMusicOrder = lastMusicOrder;
    }

    /** 进度输出：吐一句给前端（流式反馈） */
    public void emit(String message) {
        if (progress != null && message != null && !message.isEmpty()) {
            try {
                progress.accept(message);
            } catch (Exception e) {
                log.warn("[agent-tool] 进度输出失败: {}", e.getMessage());
            }
        }
    }

    /** 截断文本（进度行用） */
    public static String clip(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    /** 跨轮次上下文快照（AgentUtils 回写 MongoDB 用；字段与 FastAPI 侧一致） */
    public Map<String, Object> snapshot() {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("last_music_ids", new ArrayList<>(lastMusicIds));
        snapshot.put("last_favorite_name", lastFavoriteName);
        snapshot.put("pending_vip_order", pendingVipOrder);
        snapshot.put("pending_vip_pay", pendingVipPay);
        snapshot.put("last_vip_order", lastVipOrder);
        snapshot.put("pending_music_order", pendingMusicOrder);
        snapshot.put("pending_music_pay", pendingMusicPay);
        snapshot.put("last_music_order", lastMusicOrder);
        return snapshot;
    }
}
