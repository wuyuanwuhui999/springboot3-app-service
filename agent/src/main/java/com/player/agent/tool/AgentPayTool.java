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

/**
 * 会员 / 单曲购买工具（ReAct 原生 tool calling 用）：每次请求 new 一个，userId 由服务端绑定（不让模型传）。
 *
 * <p>与 FastAPI 侧 agent/tools/pay_tool.py 的 build_pay_tools 一一对应（工具名 / 参数语义一致）：
 * <ul>
 *   <li>queryVipPackages()                      查询上架会员套餐（名称/现价/原价/有效天数/权益）</li>
 *   <li>getUserVipInfo()                        查询当前用户会员状态（是否会员/到期时间/最近套餐）</li>
 *   <li>createVipOrder(packageId?, packageName?, confirmed)  购买套餐下单：confirmed=false 只确认，true 才下单</li>
 *   <li>payVipOrder(orderNo?, confirmed)        支付会员订单（mock）：confirmed=false 只确认，true 才支付</li>
 *   <li>createMusicOrder(musicId?, songName?, confirmed)     单曲下单：confirmed=false 只确认，true 才下单</li>
 *   <li>payMusicOrder(orderNo?, confirmed)      支付单曲订单（mock，购买后永久有效）：confirmed=false 只确认，true 才支付</li>
 * </ul>
 *
 * <p>安全约束（两步确认）：confirmed=false 只把「待确认意图」写进 {@link AgentToolContext}（5 分钟有效），不下单/不支付；
 * confirmed=true 时必须校验上下文里有未过期、套餐/订单一致的待确认记录，否则直接拒绝 —— 模型即便误传 confirmed=true 也不会凭空下单。
 *
 * <p>规则不重复实现：全部通过 {@link PayFeignClient} 调用 pay-service（getVipPackageList / getUserVipInfo / createVipOrder / payVipOrder）。
 */
@Slf4j
public class AgentPayTool {

    private final String userId;
    private final AgentMapper agentMapper;
    private final PayFeignClient payFeignClient;
    private final AgentToolContext ctx;

    public AgentPayTool(String userId, AgentMapper agentMapper, PayFeignClient payFeignClient, AgentToolContext ctx) {
        this.userId = userId;
        this.agentMapper = agentMapper;
        this.payFeignClient = payFeignClient;
        this.ctx = ctx;
    }

    // ==================== 会员套餐 / 购买（pay 模块，Feign 调用，规则不重复实现） ====================

    @Tool(name = "queryVipPackages", description = "查询当前可购买的会员套餐（名称、现价、原价、有效天数、权益）")
    public String queryVipPackages() {
        ctx.emit("正在调用工具：queryVipPackages\n");
        try {
            List<Map<String, Object>> packages = fetchPackages();
            ctx.addExecutedTool();
            if (packages.isEmpty()) {
                ctx.emit("· queryVipPackages → 没有可购买的套餐\n");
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
            log.info("[agent-pay-tool] queryVipPackages -> {} 个套餐", packages.size());
            ctx.emit("· queryVipPackages → " + AgentToolContext.clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-pay-tool] queryVipPackages 失败", e);
            ctx.emit("· queryVipPackages → 失败：" + e.getMessage() + "\n");
            return "查询会员套餐失败：" + e.getMessage();
        }
    }

    @Tool(name = "getUserVipInfo", description = "查询当前用户的会员状态（是否有效会员、到期时间、最近购买的套餐）")
    public String getUserVipInfo() {
        ctx.emit("正在调用工具：getUserVipInfo\n");
        try {
            Map<String, Object> info = fetchVipInfo();
            ctx.addExecutedTool();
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
            log.info("[agent-pay-tool] getUserVipInfo -> {}", result);
            ctx.emit("· getUserVipInfo → " + AgentToolContext.clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-pay-tool] getUserVipInfo 失败", e);
            ctx.emit("· getUserVipInfo → 失败：" + e.getMessage() + "\n");
            return "查询会员状态失败：" + e.getMessage();
        }
    }

    @Tool(name = "createVipOrder", description = "购买会员套餐（下单）。必须先 confirmed=false 向用户确认（只返回确认话术、不下单），用户明确确认后再 confirmed=true 才真正下单")
    public String createVipOrder(
            @ToolParam(description = "套餐 id（先调用 queryVipPackages 拿到 id）；与 packageName 二选一", required = false) Integer packageId,
            @ToolParam(description = "套餐名称，如「季度套餐」或「季度」（模糊匹配）；与 packageId 二选一", required = false) String packageName,
            @ToolParam(description = "用户是否已明确确认购买：第一次必须 false（只确认、不下单）；用户回复确认后再传 true", required = false) Boolean confirmed
    ) {
        ctx.emit("正在调用工具：createVipOrder\n");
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
                ctx.emit("· createVipOrder → " + AgentToolContext.clip(err, 200) + "\n");
                return err;
            }

            int pkgId = (int) longOf(pkg.get("id"));
            String pkgName = String.valueOf(pkg.get("name"));
            int days = intOf(pkg.get("durationDays"), 0);
            Map<String, Object> vipInfo = fetchVipInfo();
            if (intOf(vipInfo.get("isForever"), 0) == 1) {
                ctx.setPendingVipOrder(null);
                ctx.emit("· createVipOrder → 已是永久会员，无需购买\n");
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
                ctx.setPendingVipOrder(pending);
                ctx.setPendingVipPay(null);
                ctx.addExecutedTool();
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
                log.info("[agent-pay-tool] createVipOrder(确认前) package={}(id={}) price={}", pkgName, pkgId, money(pkg.get("price")));
                ctx.emit("· createVipOrder → " + AgentToolContext.clip(result, 200) + "\n");
                return result;
            }

            // 第二步：真正下单 —— 必须校验之前确实向用户确认过、套餐一致且未过期
            if (ctx.getPendingVipOrder() == null) {
                String reject = "还没有向用户确认过购买：请先调用 createVipOrder(confirmed=false) 把套餐/价格/到期时间告诉用户，"
                        + "等用户明确确认后再调用 createVipOrder(confirmed=true)。";
                ctx.emit("· createVipOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }
            if (now - tsOf(ctx.getPendingVipOrder()) > VIP_CONFIRM_TTL_SECONDS) {
                ctx.setPendingVipOrder(null);
                String reject = "这次确认已经超过 5 分钟失效了，请重新向用户确认购买。";
                ctx.emit("· createVipOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }
            if (longOf(ctx.getPendingVipOrder().get("packageId")) != pkgId) {
                String reject = "用户确认的套餐与本次请求不一致，请重新向用户确认要购买哪个套餐。";
                ctx.emit("· createVipOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }
            Map<String, Object> pendingOrder = agentMapper.selectPendingVipOrder(userId);
            if (pendingOrder != null) {
                ctx.setPendingVipOrder(null);
                String reject = "你已有一笔待支付订单 " + pendingOrder.get("orderNo")
                        + "（" + pendingOrder.get("packageName") + "，" + money(pendingOrder.get("price")) + " 元），"
                        + "请先完成支付后再重新下单。";
                ctx.emit("· createVipOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }

            ResultEntity res = payFeignClient.createVipOrder(userId, pkgId);
            if (res == null || !"SUCCESS".equalsIgnoreCase(res.getStatus())) {
                String msg = res == null ? "pay 服务无响应" : (res.getMsg() == null ? "未知原因" : res.getMsg());
                ctx.emit("· createVipOrder → 下单失败：" + msg + "\n");
                return "下单失败：" + msg;
            }
            Map<String, Object> data = AgentToolContext.asMap(res.getData());
            Map<String, Object> orderInfo = new LinkedHashMap<>();
            orderInfo.put("orderNo", data == null ? null : data.get("orderNo"));
            orderInfo.put("packageName", data == null || data.get("packageName") == null ? pkgName : data.get("packageName"));
            orderInfo.put("price", data == null || data.get("price") == null ? pkg.get("price") : data.get("price"));
            orderInfo.put("ts", now);
            ctx.setPendingVipOrder(null);
            ctx.setLastVipOrder(orderInfo);
            ctx.addExecutedTool();
            log.info("[agent-pay-tool] createVipOrder(已确认) -> orderNo={}", orderInfo.get("orderNo"));
            String result = "已为你下单：订单号 " + orderInfo.get("orderNo")
                    + "，套餐「" + orderInfo.get("packageName") + "」，金额 " + money(orderInfo.get("price")) + " 元，状态：待支付。";
            ctx.emit("· createVipOrder → " + AgentToolContext.clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-pay-tool] createVipOrder 失败", e);
            ctx.emit("· createVipOrder → 失败：" + e.getMessage() + "\n");
            return "下单失败：" + e.getMessage();
        }
    }

    @Tool(name = "payVipOrder", description = "支付会员订单（mock 支付，立即开通/续费会员）。必须先 confirmed=false 向用户确认（只返回支付确认话术），用户明确确认后再 confirmed=true 才真正支付")
    public String payVipOrder(
            @ToolParam(description = "订单号（省略时用刚创建的那笔订单）", required = false) String orderNo,
            @ToolParam(description = "用户是否已明确确认支付：第一次必须 false（只确认、不支付）；用户确认后再传 true", required = false) Boolean confirmed
    ) {
        ctx.emit("正在调用工具：payVipOrder\n");
        try {
            String targetOrderNo = orderNo == null ? "" : orderNo.trim();
            if (targetOrderNo.isEmpty() && ctx.getLastVipOrder() != null && ctx.getLastVipOrder().get("orderNo") != null) {
                targetOrderNo = String.valueOf(ctx.getLastVipOrder().get("orderNo"));
            }
            if (targetOrderNo.isEmpty()) {
                String msg = "目前没有可支付的订单：请先下单（createVipOrder），拿到订单号后再支付。";
                ctx.emit("· payVipOrder → " + AgentToolContext.clip(msg, 200) + "\n");
                return msg;
            }
            final String finalOrderNo = targetOrderNo;
            Map<String, Object> orderMeta = (ctx.getLastVipOrder() != null && finalOrderNo.equals(String.valueOf(ctx.getLastVipOrder().get("orderNo"))))
                    ? ctx.getLastVipOrder() : new LinkedHashMap<>();
            boolean isConfirmed = confirmed != null && confirmed;
            double now = nowSeconds();

            if (!isConfirmed) {
                Map<String, Object> pending = new LinkedHashMap<>();
                pending.put("orderNo", finalOrderNo);
                pending.put("ts", now);
                ctx.setPendingVipPay(pending);
                ctx.addExecutedTool();
                StringBuilder sb = new StringBuilder("确认支付订单 " + finalOrderNo + " 吗？");
                if (orderMeta.get("packageName") != null) {
                    sb.append("\n- 套餐：").append(orderMeta.get("packageName"));
                }
                if (orderMeta.get("price") != null) {
                    sb.append("\n- 金额：").append(money(orderMeta.get("price"))).append(" 元");
                }
                sb.append("\n确认后我会调用 mock 支付并立即为你开通/续费会员。");
                String result = sb.toString();
                log.info("[agent-pay-tool] payVipOrder(确认前) orderNo={}", finalOrderNo);
                ctx.emit("· payVipOrder → " + AgentToolContext.clip(result, 200) + "\n");
                return result;
            }

            if (ctx.getPendingVipPay() == null) {
                String reject = "还没有向用户确认过支付：请先调用 payVipOrder(confirmed=false) 把订单号/金额告诉用户，"
                        + "等用户明确确认后再调用 payVipOrder(confirmed=true)。";
                ctx.emit("· payVipOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }
            if (now - tsOf(ctx.getPendingVipPay()) > VIP_CONFIRM_TTL_SECONDS) {
                ctx.setPendingVipPay(null);
                String reject = "这次支付确认已经超过 5 分钟失效了，请重新向用户确认支付。";
                ctx.emit("· payVipOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }
            if (!finalOrderNo.equals(String.valueOf(ctx.getPendingVipPay().get("orderNo")))) {
                String reject = "用户确认支付的订单与本次请求不一致，请重新向用户确认订单号。";
                ctx.emit("· payVipOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }

            ResultEntity res = payFeignClient.payVipOrder(userId, finalOrderNo);
            if (res == null || !"SUCCESS".equalsIgnoreCase(res.getStatus())) {
                String msg = res == null ? "pay 服务无响应" : (res.getMsg() == null ? "未知原因" : res.getMsg());
                ctx.emit("· payVipOrder → 支付失败：" + msg + "\n");
                return "支付失败：" + msg;
            }
            Map<String, Object> data = AgentToolContext.asMap(res.getData());
            ctx.setPendingVipPay(null);
            ctx.setLastVipOrder(null);
            ctx.addExecutedTool();
            String expire = data == null ? null : nvl(data.get("expireTime") != null ? data.get("expireTime") : data.get("vipExpireTime"));
            log.info("[agent-pay-tool] payVipOrder(已确认) -> orderNo={} expire={}", finalOrderNo, expire);
            String result = "支付成功！会员已开通/续费，当前到期时间：" + expire + "。";
            ctx.emit("· payVipOrder → " + AgentToolContext.clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-pay-tool] payVipOrder 失败", e);
            ctx.emit("· payVipOrder → 失败：" + e.getMessage() + "\n");
            return "支付失败：" + e.getMessage();
        }
    }


    // ==================== 单曲购买（pay 模块，Feign 调用；两步确认；购买后永久有效） ====================

    @Tool(name = "createMusicOrder", description = "购买单曲（下单，购买后永久有效）。必须先 confirmed=false 向用户确认歌曲/价格（只返回确认话术、不下单），用户明确确认后再 confirmed=true 才真正下单")
    public String createMusicOrder(
            @ToolParam(description = "歌曲 id（先调用 queryMusic 或让用户确认歌曲）；与 songName 二选一", required = false) Integer musicId,
            @ToolParam(description = "歌曲名（模糊匹配；上一步只查到 1 首歌时可省略）", required = false) String songName,
            @ToolParam(description = "用户是否已明确确认购买：第一次必须 false（只确认、不下单）；用户回复确认后再传 true", required = false) Boolean confirmed
    ) {
        ctx.emit("正在调用工具：createMusicOrder\n");
        try {
            double now = nowSeconds();

            // ---------- 定位歌曲：musicId 优先，其次 songName，其次上一步唯一查询结果 ----------
            Integer targetId = null;
            if (musicId != null && musicId > 0) {
                targetId = musicId;
            } else if (songName != null && !songName.trim().isEmpty()) {
                List<Map<String, Object>> rows = agentMapper.searchMusicByKeyword(songName.trim(), 5);
                if (rows == null || rows.isEmpty()) {
                    String msg = "没有找到歌曲「" + songName.trim() + "」，请先查一下想买哪首歌。";
                    ctx.emit("· createMusicOrder → " + AgentToolContext.clip(msg, 200) + "\n");
                    return msg;
                }
                if (rows.size() > 1) {
                    StringBuilder opts = new StringBuilder();
                    for (int i = 0; i < Math.min(rows.size(), 5); i++) {
                        Map<String, Object> r = rows.get(i);
                        if (opts.length() > 0) opts.append("、");
                        opts.append(r.get("authorName")).append("《").append(r.get("songName"))
                                .append("》(id=").append(r.get("id")).append(")");
                    }
                    String msg = "「" + songName.trim() + "」匹配到多首歌：" + opts + "。请向用户确认是哪一首，再用 musicId 调用。";
                    ctx.emit("· createMusicOrder → " + AgentToolContext.clip(msg, 200) + "\n");
                    return msg;
                }
                targetId = (int) longOf(rows.get(0).get("id"));
            } else {
                List<Long> lastIds = ctx.getLastMusicIds();
                if (lastIds.size() == 1) {
                    targetId = lastIds.get(0).intValue();
                } else if (lastIds.size() > 1) {
                    String msg = "上一步查到多首歌，请告诉我要购买哪一首（歌曲名或 id）。";
                    ctx.emit("· createMusicOrder → " + AgentToolContext.clip(msg, 200) + "\n");
                    return msg;
                } else {
                    String msg = "请告诉我要购买哪首单曲（歌曲名，或先让我查一下歌曲）。";
                    ctx.emit("· createMusicOrder → " + AgentToolContext.clip(msg, 200) + "\n");
                    return msg;
                }
            }

            Map<String, Object> sale = fetchMusicSaleInfo(targetId);
            if (sale == null) {
                String msg = "查询歌曲失败：歌曲不存在。";
                ctx.emit("· createMusicOrder → " + AgentToolContext.clip(msg, 200) + "\n");
                return msg;
            }
            String song = sale.get("songName") == null ? "" : String.valueOf(sale.get("songName"));
            String author = sale.get("authorName") == null ? "" : String.valueOf(sale.get("authorName"));
            if (!isTrue(sale.get("canBuy"))) {
                ctx.setPendingMusicOrder(null);
                String msg = intOf(sale.get("needVip"), 0) != 1
                        ? "《" + song + "》是免费歌曲，无需购买，直接就能听。"
                        : "《" + song + "》暂不支持单曲购买。";
                ctx.emit("· createMusicOrder → " + AgentToolContext.clip(msg, 200) + "\n");
                return msg;
            }

            Map<String, Object> vipInfo = fetchVipInfo();
            if (isTrue(vipInfo.get("isVip"))) {
                ctx.setPendingMusicOrder(null);
                String msg = "您已是会员，可直接播放完整版，无需购买。";
                ctx.emit("· createMusicOrder → " + AgentToolContext.clip(msg, 200) + "\n");
                return msg;
            }
            if (fetchMusicPurchased(targetId)) {
                ctx.setPendingMusicOrder(null);
                String msg = "你已购买过单曲《" + song + "》，无需重复购买，可以直接播放完整版。";
                ctx.emit("· createMusicOrder → " + AgentToolContext.clip(msg, 200) + "\n");
                return msg;
            }

            boolean isConfirmed = confirmed != null && confirmed;
            if (!isConfirmed) {
                Map<String, Object> pending = new LinkedHashMap<>();
                pending.put("musicId", targetId);
                pending.put("songName", song);
                pending.put("price", sale.get("price"));
                pending.put("ts", now);
                ctx.setPendingMusicOrder(pending);
                ctx.setPendingMusicPay(null);
                ctx.addExecutedTool();
                StringBuilder sb = new StringBuilder("确认购买单曲《" + song + "》吗？");
                if (!author.isEmpty()) {
                    sb.append("\n- 歌手：").append(author);
                }
                sb.append("\n- 价格：").append(money(sale.get("price"))).append(" 元");
                sb.append("\n- 购买后永久有效，可反复播放完整版（不受会员到期影响）");
                sb.append("\n回复「确认」我就为你下单；回复「取消」则不购买。");
                String result = sb.toString();
                log.info("[agent-pay-tool] createMusicOrder(确认前) musicId={} song={} price={}",
                        targetId, song, money(sale.get("price")));
                ctx.emit("· createMusicOrder → " + AgentToolContext.clip(result, 200) + "\n");
                return result;
            }

            // 第二步：真正下单 —— 必须校验之前确实向用户确认过、歌曲一致且未过期
            if (ctx.getPendingMusicOrder() == null) {
                String reject = "还没有向用户确认过购买：请先调用 createMusicOrder(confirmed=false) 把歌曲/价格告诉用户，"
                        + "等用户明确确认后再调用 createMusicOrder(confirmed=true)。";
                ctx.emit("· createMusicOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }
            if (now - tsOf(ctx.getPendingMusicOrder()) > VIP_CONFIRM_TTL_SECONDS) {
                ctx.setPendingMusicOrder(null);
                String reject = "这次确认已经超过 5 分钟失效了，请重新向用户确认购买。";
                ctx.emit("· createMusicOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }
            if (longOf(ctx.getPendingMusicOrder().get("musicId")) != targetId.longValue()) {
                String reject = "用户确认的歌曲与本次请求不一致，请重新向用户确认要购买哪首歌。";
                ctx.emit("· createMusicOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }

            ResultEntity res = payFeignClient.createMusicOrder(userId, targetId);
            if (res == null || !"SUCCESS".equalsIgnoreCase(res.getStatus())) {
                String msg = res == null ? "pay 服务无响应" : (res.getMsg() == null ? "未知原因" : res.getMsg());
                ctx.emit("· createMusicOrder → 下单失败：" + msg + "\n");
                return "下单失败：" + msg;
            }
            Map<String, Object> data = AgentToolContext.asMap(res.getData());
            Map<String, Object> orderInfo = new LinkedHashMap<>();
            orderInfo.put("orderNo", data == null ? null : data.get("orderNo"));
            orderInfo.put("musicId", targetId);
            orderInfo.put("songName", data == null || data.get("songName") == null ? song : data.get("songName"));
            orderInfo.put("price", data == null || data.get("price") == null ? sale.get("price") : data.get("price"));
            orderInfo.put("ts", now);
            ctx.setPendingMusicOrder(null);
            ctx.setLastMusicOrder(orderInfo);
            ctx.addExecutedTool();
            log.info("[agent-pay-tool] createMusicOrder(已确认) -> orderNo={} musicId={}", orderInfo.get("orderNo"), targetId);
            String result = "已为你下单：订单号 " + orderInfo.get("orderNo")
                    + "，单曲《" + orderInfo.get("songName") + "》，金额 " + money(orderInfo.get("price"))
                    + " 元，状态：待支付。回复「确认支付」我就为你支付。";
            ctx.emit("· createMusicOrder → " + AgentToolContext.clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-pay-tool] createMusicOrder 失败", e);
            ctx.emit("· createMusicOrder → 失败：" + e.getMessage() + "\n");
            return "下单失败：" + e.getMessage();
        }
    }

    @Tool(name = "payMusicOrder", description = "支付单曲订单（mock 支付，支付后永久拥有该单曲）。必须先 confirmed=false 向用户确认（只返回支付确认话术），用户明确确认后再 confirmed=true 才真正支付")
    public String payMusicOrder(
            @ToolParam(description = "订单号（省略时用刚创建的那笔单曲订单）", required = false) String orderNo,
            @ToolParam(description = "用户是否已明确确认支付：第一次必须 false（只确认、不支付）；用户确认后再传 true", required = false) Boolean confirmed
    ) {
        ctx.emit("正在调用工具：payMusicOrder\n");
        try {
            String targetOrderNo = orderNo == null ? "" : orderNo.trim();
            if (targetOrderNo.isEmpty() && ctx.getLastMusicOrder() != null && ctx.getLastMusicOrder().get("orderNo") != null) {
                targetOrderNo = String.valueOf(ctx.getLastMusicOrder().get("orderNo"));
            }
            if (targetOrderNo.isEmpty()) {
                String msg = "目前没有可支付的单曲订单：请先下单（createMusicOrder），拿到订单号后再支付。";
                ctx.emit("· payMusicOrder → " + AgentToolContext.clip(msg, 200) + "\n");
                return msg;
            }
            final String finalOrderNo = targetOrderNo;
            Map<String, Object> orderMeta = (ctx.getLastMusicOrder() != null && finalOrderNo.equals(String.valueOf(ctx.getLastMusicOrder().get("orderNo"))))
                    ? ctx.getLastMusicOrder() : new LinkedHashMap<>();
            boolean isConfirmed = confirmed != null && confirmed;
            double now = nowSeconds();

            if (!isConfirmed) {
                Map<String, Object> pending = new LinkedHashMap<>();
                pending.put("orderNo", finalOrderNo);
                pending.put("ts", now);
                ctx.setPendingMusicPay(pending);
                ctx.addExecutedTool();
                StringBuilder sb = new StringBuilder("确认支付单曲订单 " + finalOrderNo + " 吗？");
                if (orderMeta.get("songName") != null) {
                    sb.append("\n- 单曲：《").append(orderMeta.get("songName")).append("》");
                }
                if (orderMeta.get("price") != null) {
                    sb.append("\n- 金额：").append(money(orderMeta.get("price"))).append(" 元");
                }
                sb.append("\n确认后我会调用 mock 支付，购买后永久有效。");
                String result = sb.toString();
                log.info("[agent-pay-tool] payMusicOrder(确认前) orderNo={}", finalOrderNo);
                ctx.emit("· payMusicOrder → " + AgentToolContext.clip(result, 200) + "\n");
                return result;
            }

            if (ctx.getPendingMusicPay() == null) {
                String reject = "还没有向用户确认过支付：请先调用 payMusicOrder(confirmed=false) 把订单号/金额告诉用户，"
                        + "等用户明确确认后再调用 payMusicOrder(confirmed=true)。";
                ctx.emit("· payMusicOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }
            if (now - tsOf(ctx.getPendingMusicPay()) > VIP_CONFIRM_TTL_SECONDS) {
                ctx.setPendingMusicPay(null);
                String reject = "这次支付确认已经超过 5 分钟失效了，请重新向用户确认支付。";
                ctx.emit("· payMusicOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }
            if (!finalOrderNo.equals(String.valueOf(ctx.getPendingMusicPay().get("orderNo")))) {
                String reject = "用户确认支付的订单与本次请求不一致，请重新向用户确认订单号。";
                ctx.emit("· payMusicOrder → " + AgentToolContext.clip(reject, 200) + "\n");
                return reject;
            }

            ResultEntity res = payFeignClient.payMusicOrder(userId, finalOrderNo);
            if (res == null || !"SUCCESS".equalsIgnoreCase(res.getStatus())) {
                String msg = res == null ? "pay 服务无响应" : (res.getMsg() == null ? "未知原因" : res.getMsg());
                ctx.emit("· payMusicOrder → 支付失败：" + msg + "\n");
                return "支付失败：" + msg;
            }
            Map<String, Object> data = AgentToolContext.asMap(res.getData());
            ctx.setPendingMusicPay(null);
            ctx.setLastMusicOrder(null);
            ctx.addExecutedTool();
            String song = data != null && data.get("songName") != null
                    ? String.valueOf(data.get("songName"))
                    : (orderMeta.get("songName") == null ? "" : String.valueOf(orderMeta.get("songName")));
            log.info("[agent-pay-tool] payMusicOrder(已确认) -> orderNo={} song={}", finalOrderNo, song);
            String result = "支付成功！单曲《" + song + "》已购买，永久有效，现在可以播放完整版了。";
            ctx.emit("· payMusicOrder → " + AgentToolContext.clip(result, 200) + "\n");
            return result;
        } catch (Exception e) {
            log.error("[agent-pay-tool] payMusicOrder 失败", e);
            ctx.emit("· payMusicOrder → 失败：" + e.getMessage() + "\n");
            return "支付失败：" + e.getMessage();
        }
    }

    // ==================== 会员/单曲工具的内部辅助 ====================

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
            Map<String, Object> map = AgentToolContext.asMap(item);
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
        Map<String, Object> map = AgentToolContext.asMap(res.getData());
        return map == null ? new LinkedHashMap<>() : map;
    }

    /** 单曲售卖信息（pay 模块 getMusicSaleInfo；失败/异常返回 null） */
    private Map<String, Object> fetchMusicSaleInfo(int musicId) {
        if (payFeignClient == null) {
            return null;
        }
        ResultEntity res = payFeignClient.getMusicSaleInfo(musicId);
        if (res == null || !"SUCCESS".equalsIgnoreCase(res.getStatus())) {
            return null;
        }
        return AgentToolContext.asMap(res.getData());
    }

    /** 是否已购买该单曲（pay 模块 isMusicPurchased；失败按未购买处理） */
    private boolean fetchMusicPurchased(int musicId) {
        if (payFeignClient == null) {
            return false;
        }
        try {
            ResultEntity res = payFeignClient.isMusicPurchased(userId, musicId);
            if (res == null || !"SUCCESS".equalsIgnoreCase(res.getStatus())) {
                return false;
            }
            Map<String, Object> data = AgentToolContext.asMap(res.getData());
            return data != null && isTrue(data.get("isPurchased"));
        } catch (Exception e) {
            log.warn("[agent-pay-tool] 查询已购单曲失败: {}", e.getMessage());
            return false;
        }
    }
}