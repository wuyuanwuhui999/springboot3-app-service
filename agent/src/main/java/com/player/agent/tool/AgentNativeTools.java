package com.player.agent.tool;

import com.player.agent.client.PayFeignClient;
import com.player.agent.mapper.AgentMapper;
import com.player.common.entity.ResultEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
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
 *   <li>queryVipPackages()                             查询上架会员套餐（名称/现价/原价/天数/权益）</li>
 *   <li>getUserVipInfo()                               查询当前用户会员状态（是否会员/到期时间）</li>
 *   <li>createVipOrder(packageId?, packageName?, confirmed)   购买套餐下单：confirmed=false 只确认，true 才下单</li>
 *   <li>payVipOrder(orderNo?, confirmed)                      支付订单（mock）：confirmed=false 只确认，true 才支付</li>
 * </ul>
 *
 * <p>会员购买的安全约束（与 FastAPI 侧一致）：下单/支付都要求「两步确认」——confirmed=false 时只把待确认意图写入上下文
 * （5 分钟有效），真正执行（confirmed=true）时必须校验上下文里有未过期、套餐/订单一致的待确认记录，否则直接拒绝；
 * 所以模型即便误传 confirmed=true 也不会凭空下单。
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
    private final PayFeignClient payFeignClient;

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

    /** 进度输出（流式反馈用，可为 null）：每步工具调用前/后各吐一句 */
    private final Consumer<String> progress;
    /** 实际执行过的工具次数（异常时的兜底判断用：执行过写操作就不能再走旧路径重复执行） */
    private int executedTools = 0;

    public AgentNativeTools(String userId, AgentMapper agentMapper, AgentMusicTool agentMusicTool,
                            PayFeignClient payFeignClient) {
        this(userId, agentMapper, agentMusicTool, payFeignClient, null, null);
    }

    public AgentNativeTools(String userId, AgentMapper agentMapper, AgentMusicTool agentMusicTool,
                            PayFeignClient payFeignClient, Map<String, Object> initialContext,
                            Consumer<String> progress) {
        this.userId = userId;
        this.agentMapper = agentMapper;
        this.agentMusicTool = agentMusicTool;
        this.payFeignClient = payFeignClient;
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
            // 会员购买上下文：待确认下单 / 待确认支付 / 刚创建的订单
            this.pendingVipOrder = asMap(initialContext.get("pending_vip_order"));
            this.pendingVipPay = asMap(initialContext.get("pending_vip_pay"));
            this.lastVipOrder = asMap(initialContext.get("last_vip_order"));
        }
    }

    /** Mongo 返回的嵌套文档（Document/Map）统一转成 Map（没有则 null） */
    private static Map<String, Object> asMap(Object value) {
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
            // 进度行只显示「找到 N 首歌」：歌曲清单由前端把 <music> 标签渲染成表格，避免重复
            emit("· queryMusic → " + (rows == null || rows.isEmpty()
                    ? "没有找到符合条件的歌曲"
                    : "找到 " + rows.size() + " 首歌（歌曲清单见下方表格）") + "\n");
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

    // ==================== 会员套餐 / 购买（pay 模块，Feign 调用，规则不重复实现） ====================

    @Tool(name = "queryVipPackages", description = "查询当前可购买的会员套餐（名称、现价、原价、有效天数、权益）")
    public String queryVipPackages() {
        emit("正在调用工具：queryVipPackages\n");
        try {
            List<Map<String, Object>> packages = fetchPackages();
            executedTools++;
            if (packages.isEmpty()) {
                emit("· queryVipPackages → 没有可购买的套餐\n");
                return "暂时没有可购买的会员套餐。";
            }
            StringBuilder sb = new StringBuilder("当前可购买的会员套餐（共 " + packages.size() + " 个）：");
            int idx = 1;
            for (Map<String, Object> pkg : packages) {
                int days = intOf(pkg.get("durationDays"), 0);
                String daysText = days > 0 ? days + " 天" : "永久有效";
                String original = pkg.get("originalPrice") == null ? "" : "（原价 " + money(pkg.get("originalPrice")) + " 元）";
                String desc = pkg.get("description") == null ? "" : "，" + pkg.get("description");
                String recommend = intOf(pkg.get("isRecommend"), 0) == 1 ? "【推荐】" : "";
                sb.append("\n").append(idx++).append(". ").append(pkg.get("name"))
                        .append("（id=").append(pkg.get("id")).append("）")
                        .append(money(pkg.get("price"))).append(" 元").append(original)
                        .append("，").append(daysText).append(desc).append(recommend);
            }
            String result = sb.toString();
            log.info("[agent-native] queryVipPackages -> {} 个套餐", packages.size());
            emit("· queryVipPackages → " + clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-native] queryVipPackages 失败", e);
            emit("· queryVipPackages → 失败：" + e.getMessage() + "\n");
            return "查询会员套餐失败：" + e.getMessage();
        }
    }

    @Tool(name = "getUserVipInfo", description = "查询当前用户的会员状态（是否有效会员、到期时间、最近购买的套餐）")
    public String getUserVipInfo() {
        emit("正在调用工具：getUserVipInfo\n");
        try {
            Map<String, Object> info = fetchVipInfo();
            executedTools++;
            String result;
            if (intOf(info.get("isForever"), 0) == 1) {
                result = "你当前是永久会员，无需再购买套餐。";
            } else if (Boolean.TRUE.equals(info.get("isVip")) || "true".equalsIgnoreCase(String.valueOf(info.get("isVip")))) {
                result = "你当前是有效会员，套餐「" + nvl(info.get("packageName")) + "」，到期时间 " + nvl(info.get("expireTime")) + "。";
            } else if (Boolean.TRUE.equals(info.get("isExpired")) || "true".equalsIgnoreCase(String.valueOf(info.get("isExpired")))) {
                result = "你还不是有效会员：此前购买过「" + nvl(info.get("packageName")) + "」，已于 " + nvl(info.get("expireTime")) + " 过期。";
            } else {
                result = "你还不是会员，暂无购买记录。";
            }
            log.info("[agent-native] getUserVipInfo -> {}", result);
            emit("· getUserVipInfo → " + clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-native] getUserVipInfo 失败", e);
            emit("· getUserVipInfo → 失败：" + e.getMessage() + "\n");
            return "查询会员状态失败：" + e.getMessage();
        }
    }

    @Tool(name = "createVipOrder", description = "购买会员套餐（下单）。必须先 confirmed=false 向用户确认（只返回确认话术、不下单），用户明确确认后再 confirmed=true 才真正下单")
    public String createVipOrder(
            @ToolParam(description = "套餐 id（先调用 queryVipPackages 拿到 id）；与 packageName 二选一", required = false) Integer packageId,
            @ToolParam(description = "套餐名称，如「季度套餐」或「季度」（模糊匹配）；与 packageId 二选一", required = false) String packageName,
            @ToolParam(description = "用户是否已明确确认购买：第一次必须 false（只确认、不下单）；用户回复确认后再传 true", required = false) Boolean confirmed
    ) {
        emit("正在调用工具：createVipOrder\n");
        try {
            List<Map<String, Object>> packages = fetchPackages();
            Map<String, Object> pkg = null;
            String err = null;
            if (packageId != null && packageId > 0) {
                for (Map<String, Object> p : packages) {
                    if (longOf(p.get("id")) == packageId.longValue()) {
                        pkg = p;
                        break;
                    }
                }
                if (pkg == null) {
                    err = "没有找到 id=" + packageId + " 的上架套餐，请先调用 queryVipPackages 查看可选套餐。";
                }
            } else {
                String name = packageName == null ? "" : packageName.trim();
                if (name.isEmpty()) {
                    err = "请提供套餐名称或套餐 id（可先调用 queryVipPackages 查看）。";
                } else {
                    List<Map<String, Object>> exact = new ArrayList<>();
                    List<Map<String, Object>> fuzzy = new ArrayList<>();
                    for (Map<String, Object> p : packages) {
                        String pn = String.valueOf(p.get("name") == null ? "" : p.get("name")).trim();
                        if (pn.equals(name)) {
                            exact.add(p);
                        }
                        if (pn.contains(name)) {
                            fuzzy.add(p);
                        }
                    }
                    if (exact.size() == 1) {
                        pkg = exact.get(0);
                    } else if (exact.isEmpty() && fuzzy.size() == 1) {
                        pkg = fuzzy.get(0);
                    } else if (fuzzy.size() > 1) {
                        StringBuilder opts = new StringBuilder();
                        for (Map<String, Object> p : fuzzy) {
                            if (opts.length() > 0) opts.append("、");
                            opts.append(p.get("name")).append("（id=").append(p.get("id")).append("）");
                        }
                        err = "「" + name + "」匹配到多个套餐：" + opts + "。请先向用户确认是哪一个，再用 packageId 调用。";
                    } else {
                        StringBuilder opts = new StringBuilder();
                        for (Map<String, Object> p : packages) {
                            if (opts.length() > 0) opts.append("、");
                            opts.append(p.get("name")).append("（id=").append(p.get("id")).append("）");
                        }
                        err = "没有找到名称包含「" + name + "」的套餐。可选套餐：" + opts;
                    }
                }
            }
            if (err != null) {
                emit("· createVipOrder → " + clip(err, 200) + "\n");
                return err;
            }

            int pkgId = (int) longOf(pkg.get("id"));
            String pkgName = String.valueOf(pkg.get("name"));
            int days = intOf(pkg.get("durationDays"), 0);
            Map<String, Object> vipInfo = fetchVipInfo();
            if (intOf(vipInfo.get("isForever"), 0) == 1) {
                pendingVipOrder = null;
                emit("· createVipOrder → 已是永久会员，无需购买\n");
                return "你已经是永久会员了，无需购买套餐。";
            }
            boolean isConfirmed = confirmed != null && confirmed;
            double now = nowSeconds();

            if (!isConfirmed) {
                Map<String, Object> pending = new LinkedHashMap<>();
                pending.put("packageId", pkgId);
                pending.put("packageName", pkgName);
                pending.put("price", pkg.get("price"));
                pending.put("durationDays", days);
                pending.put("ts", now);
                pendingVipOrder = pending;
                pendingVipPay = null;
                executedTools++;
                StringBuilder sb = new StringBuilder("确认购买「" + pkgName + "」吗？");
                String original = pkg.get("originalPrice") == null ? "" : "（原价 " + money(pkg.get("originalPrice")) + " 元）";
                sb.append("\n- 价格：").append(money(pkg.get("price"))).append(" 元").append(original);
                sb.append("\n- 有效期：").append(days > 0 ? days + " 天" : "永久有效");
                if (isTrue(vipInfo.get("isVip"))) {
                    sb.append("\n- 你当前会员到期时间：").append(nvl(vipInfo.get("expireTime")))
                            .append("，购买后到期时间：").append(vipExpireAfter(vipInfo, days)).append("（续费叠加）");
                } else if (isTrue(vipInfo.get("isExpired"))) {
                    sb.append("\n- 你之前的会员已于 ").append(nvl(vipInfo.get("expireTime")))
                            .append(" 过期，购买后到期时间：").append(vipExpireAfter(vipInfo, days));
                }
                sb.append("\n回复「确认」我就为你下单；回复「取消」则不购买。");
                String result = sb.toString();
                log.info("[agent-native] createVipOrder(确认前) package={}(id={}) price={}", pkgName, pkgId, money(pkg.get("price")));
                emit("· createVipOrder → " + clip(result, 200) + "\n");
                return result;
            }

            // 第二步：真正下单 —— 必须校验之前确实向用户确认过、套餐一致且未过期
            if (pendingVipOrder == null) {
                String reject = "还没有向用户确认过购买：请先调用 createVipOrder(confirmed=false) 把套餐/价格/到期时间告诉用户，"
                        + "等用户明确确认后再调用 createVipOrder(confirmed=true)。";
                emit("· createVipOrder → " + clip(reject, 200) + "\n");
                return reject;
            }
            if (now - tsOf(pendingVipOrder) > VIP_CONFIRM_TTL_SECONDS) {
                pendingVipOrder = null;
                String reject = "这次确认已经超过 5 分钟失效了，请重新向用户确认购买。";
                emit("· createVipOrder → " + clip(reject, 200) + "\n");
                return reject;
            }
            if (longOf(pendingVipOrder.get("packageId")) != pkgId) {
                String reject = "用户确认的套餐与本次请求不一致，请重新向用户确认要购买哪个套餐。";
                emit("· createVipOrder → " + clip(reject, 200) + "\n");
                return reject;
            }
            Map<String, Object> pendingOrder = agentMapper.selectPendingVipOrder(userId);
            if (pendingOrder != null) {
                pendingVipOrder = null;
                String reject = "你已有一笔待支付订单 " + pendingOrder.get("orderNo")
                        + "（" + pendingOrder.get("packageName") + "，" + money(pendingOrder.get("price")) + " 元），"
                        + "请先完成支付后再重新下单。";
                emit("· createVipOrder → " + clip(reject, 200) + "\n");
                return reject;
            }

            ResultEntity res = payFeignClient.createVipOrder(userId, pkgId);
            if (res == null || !"SUCCESS".equalsIgnoreCase(res.getStatus())) {
                String msg = res == null ? "pay 服务无响应" : (res.getMsg() == null ? "未知原因" : res.getMsg());
                emit("· createVipOrder → 下单失败：" + msg + "\n");
                return "下单失败：" + msg;
            }
            Map<String, Object> data = asMap(res.getData());
            Map<String, Object> orderInfo = new LinkedHashMap<>();
            orderInfo.put("orderNo", data == null ? null : data.get("orderNo"));
            orderInfo.put("packageName", data == null || data.get("packageName") == null ? pkgName : data.get("packageName"));
            orderInfo.put("price", data == null || data.get("price") == null ? pkg.get("price") : data.get("price"));
            orderInfo.put("ts", now);
            pendingVipOrder = null;
            lastVipOrder = orderInfo;
            executedTools++;
            log.info("[agent-native] createVipOrder(已确认) -> orderNo={}", orderInfo.get("orderNo"));
            String result = "已为你下单：订单号 " + orderInfo.get("orderNo")
                    + "，套餐「" + orderInfo.get("packageName") + "」，金额 " + money(orderInfo.get("price")) + " 元，状态：待支付。";
            emit("· createVipOrder → " + clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-native] createVipOrder 失败", e);
            emit("· createVipOrder → 失败：" + e.getMessage() + "\n");
            return "下单失败：" + e.getMessage();
        }
    }

    @Tool(name = "payVipOrder", description = "支付会员订单（mock 支付，立即开通/续费会员）。必须先 confirmed=false 向用户确认（只返回支付确认话术），用户明确确认后再 confirmed=true 才真正支付")
    public String payVipOrder(
            @ToolParam(description = "订单号（省略时用刚创建的那笔订单）", required = false) String orderNo,
            @ToolParam(description = "用户是否已明确确认支付：第一次必须 false（只确认、不支付）；用户确认后再传 true", required = false) Boolean confirmed
    ) {
        emit("正在调用工具：payVipOrder\n");
        try {
            String targetOrderNo = orderNo == null ? "" : orderNo.trim();
            if (targetOrderNo.isEmpty() && lastVipOrder != null && lastVipOrder.get("orderNo") != null) {
                targetOrderNo = String.valueOf(lastVipOrder.get("orderNo"));
            }
            if (targetOrderNo.isEmpty()) {
                String msg = "目前没有可支付的订单：请先下单（createVipOrder），拿到订单号后再支付。";
                emit("· payVipOrder → " + clip(msg, 200) + "\n");
                return msg;
            }
            final String finalOrderNo = targetOrderNo;
            Map<String, Object> orderMeta = (lastVipOrder != null && finalOrderNo.equals(String.valueOf(lastVipOrder.get("orderNo"))))
                    ? lastVipOrder : new LinkedHashMap<>();
            boolean isConfirmed = confirmed != null && confirmed;
            double now = nowSeconds();

            if (!isConfirmed) {
                Map<String, Object> pending = new LinkedHashMap<>();
                pending.put("orderNo", finalOrderNo);
                pending.put("ts", now);
                pendingVipPay = pending;
                executedTools++;
                StringBuilder sb = new StringBuilder("确认支付订单 " + finalOrderNo + " 吗？");
                if (orderMeta.get("packageName") != null) {
                    sb.append("\n- 套餐：").append(orderMeta.get("packageName"));
                }
                if (orderMeta.get("price") != null) {
                    sb.append("\n- 金额：").append(money(orderMeta.get("price"))).append(" 元");
                }
                sb.append("\n确认后我会调用 mock 支付并立即为你开通/续费会员。");
                String result = sb.toString();
                log.info("[agent-native] payVipOrder(确认前) orderNo={}", finalOrderNo);
                emit("· payVipOrder → " + clip(result, 200) + "\n");
                return result;
            }

            if (pendingVipPay == null) {
                String reject = "还没有向用户确认过支付：请先调用 payVipOrder(confirmed=false) 把订单号/金额告诉用户，"
                        + "等用户明确确认后再调用 payVipOrder(confirmed=true)。";
                emit("· payVipOrder → " + clip(reject, 200) + "\n");
                return reject;
            }
            if (now - tsOf(pendingVipPay) > VIP_CONFIRM_TTL_SECONDS) {
                pendingVipPay = null;
                String reject = "这次支付确认已经超过 5 分钟失效了，请重新向用户确认支付。";
                emit("· payVipOrder → " + clip(reject, 200) + "\n");
                return reject;
            }
            if (!finalOrderNo.equals(String.valueOf(pendingVipPay.get("orderNo")))) {
                String reject = "用户确认支付的订单与本次请求不一致，请重新向用户确认订单号。";
                emit("· payVipOrder → " + clip(reject, 200) + "\n");
                return reject;
            }

            ResultEntity res = payFeignClient.payVipOrder(userId, finalOrderNo);
            if (res == null || !"SUCCESS".equalsIgnoreCase(res.getStatus())) {
                String msg = res == null ? "pay 服务无响应" : (res.getMsg() == null ? "未知原因" : res.getMsg());
                emit("· payVipOrder → 支付失败：" + msg + "\n");
                return "支付失败：" + msg;
            }
            Map<String, Object> data = asMap(res.getData());
            pendingVipPay = null;
            lastVipOrder = null;
            executedTools++;
            String expire = data == null ? null : nvl(data.get("expireTime") != null ? data.get("expireTime") : data.get("vipExpireTime"));
            log.info("[agent-native] payVipOrder(已确认) -> orderNo={} expire={}", finalOrderNo, expire);
            String result = "支付成功！会员已开通/续费，当前到期时间：" + expire + "。";
            emit("· payVipOrder → " + clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-native] payVipOrder 失败", e);
            emit("· payVipOrder → 失败：" + e.getMessage() + "\n");
            return "支付失败：" + e.getMessage();
        }
    }

    // ==================== 会员工具的内部辅助 ====================

    private static final long VIP_CONFIRM_TTL_SECONDS = 300;
    private static final DateTimeFormatter DATE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static String money(Object value) {
        try {
            return String.format(java.util.Locale.ROOT, "%.2f", Double.parseDouble(String.valueOf(value)));
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    private static double nowSeconds() {
        return System.currentTimeMillis() / 1000.0;
    }

    private static double tsOf(Map<String, Object> map) {
        if (map == null) {
            return 0d;
        }
        Object value = map.get("ts");
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (Exception e) {
            return 0d;
        }
    }

    private static long longOf(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (Exception e) {
            return 0L;
        }
    }

    private static int intOf(Object value, int defaultValue) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception e) {
            return defaultValue;
        }
    }

    private static boolean isTrue(Object value) {
        return Boolean.TRUE.equals(value) || "true".equalsIgnoreCase(String.valueOf(value)) || "1".equals(String.valueOf(value));
    }

    private static String nvl(Object value) {
        return value == null ? "-" : String.valueOf(value);
    }

    /** 按 pay 的续费叠加规则算「购买后的到期时间」：base = max(now, 当前到期时间) + 天数 */
    private static String vipExpireAfter(Map<String, Object> vipInfo, int durationDays) {
        if (durationDays <= 0) {
            return "永久有效";
        }
        LocalDateTime base = LocalDateTime.now();
        Object expireRaw = vipInfo == null ? null : vipInfo.get("expireTime");
        if (expireRaw != null) {
            String text = String.valueOf(expireRaw);
            try {
                LocalDateTime expire = LocalDateTime.parse(text.length() > 19 ? text.substring(0, 19) : text, DATE_TIME_FMT);
                if (expire.isAfter(base)) {
                    base = expire;
                }
            } catch (Exception ignore) {
                // 解析失败就按当前时间算
            }
        }
        return base.plusDays(durationDays).format(DATE_TIME_FMT);
    }

    /** 拉上架套餐列表（pay 模块 getVipPackageList，失败/异常返回空列表） */
    private List<Map<String, Object>> fetchPackages() {
        if (payFeignClient == null) {
            return List.of();
        }
        ResultEntity res = payFeignClient.getVipPackageList();
        if (res == null || !"SUCCESS".equalsIgnoreCase(res.getStatus()) || !(res.getData() instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> packages = new ArrayList<>();
        for (Object item : list) {
            Map<String, Object> map = asMap(item);
            if (map != null && !map.isEmpty()) {
                packages.add(map);
            }
        }
        return packages;
    }

    /** 拉当前用户会员情况（pay 模块 getUserVipInfo） */
    private Map<String, Object> fetchVipInfo() {
        if (payFeignClient == null) {
            return new LinkedHashMap<>();
        }
        ResultEntity res = payFeignClient.getUserVipInfo(userId);
        if (res == null || !"SUCCESS".equalsIgnoreCase(res.getStatus())) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> map = asMap(res.getData());
        return map == null ? new LinkedHashMap<>() : map;
    }

    /** 跨轮次上下文快照（AgentUtils 回写 MongoDB 用；字段与 FastAPI 侧一致） */
    public Map<String, Object> getContextSnapshot() {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("last_music_ids", new ArrayList<>(lastMusicIds));
        snapshot.put("last_favorite_name", lastFavoriteName);
        snapshot.put("pending_vip_order", pendingVipOrder);
        snapshot.put("pending_vip_pay", pendingVipPay);
        snapshot.put("last_vip_order", lastVipOrder);
        return snapshot;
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
