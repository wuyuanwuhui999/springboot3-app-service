# agent 智能体模块接口文档

> 服务名：agent-service | 端口：3010 | 路径前缀：/service/agent

## 概述

智能体模块：AI 智能体对话（**HTTP 流式，唯一对话入口；WebSocket 接口已移除**）+ 聊天历史查询。

## 鉴权

均需 token（HTTP 通过 `Authorization` 头，网关解析后注入 `X-User-Id`）。

## 接口总览

| 方法 | 接口 | 作用 | 鉴权 |
|------|------|------|------|
| POST | /service/agent/chat | 智能体对话（HTTP 流式） | 需 |
| GET | /service/agent/getChatSessionList | 会话列表（每个 chatId 一条，分页） | 需 |
| GET | /service/agent/getChatHistoryDetail | 会话详情（某 chatId 的多轮对话，分页） | 需 |

## 接口详情

### 1. HTTP 流式智能体对话
- 接口：`POST /service/agent/chat`（`produces = text/html;charset=utf-8`，返回 `Flux<String>` 流式）
- 作用：与智能体对话（**唯一对话入口**）；入参 prompt、chatId、modelId、type、language，用户身份由网关透传 `X-User-Id` 头（MongoDB 会话记忆 + MySQL chat_history 双写）
- 入参：`X-User-Id`（Header）+ Body（AgentParamsEntity：`prompt`、`chatId`、`modelId`、`type`、`language`）；`type`/`language` 仅保留兼容（业务不依赖）
- **2026-01 变更**：移除 `showThink`、`tenantId` 两个入参 —— 流式接口**固定禁用思考模式**（不返回思考内容，ollama 侧固定 `disableThinking()`）；`tenant_id` 固定写死为 `music`（`chat_history` 落库与会话列表/详情查询都只用 `music`，两端一致）；老客户端多传这两个字段会被忽略，不影响调用
- 出参：流式文本（非 ResultEntity）
- 出参示例：
（流式文本，非 ResultEntity）示例输出：`用户想查询歌手为周杰伦的歌曲\n\n1. 《稻香》 - 周杰伦 ...`

### 2. 会话列表（每个会话 id 一条）
- 接口：`GET /service/agent/getChatSessionList`
- 作用：按 `chat_id` 分组返回当前用户的智能体会话列表（**每个会话只返回一条**，不再是每条聊天记录一行），按最后对话时间倒序分页
- 入参：`X-User-Id`（Header）+ Query：`pageNum`（默认 1）、`pageSize`（默认 10，最大 100）
- 数据范围：只查当前用户 **`tenant_id = 'music'`** 的聊天历史（`chat_history` 里还有其它租户的会话，不会返回）
- 出参：ResultEntity，`data` 为会话列表，**`total` 为会话数**（`COUNT(DISTINCT chat_id)`，不是消息条数）
- 字段：

  | 字段 | 说明 |
  |------|------|
  | chatId | 会话 id（点击会话后用它对 `getChatHistoryDetail` 拉该会话的多轮对话） |
  | title | 会话标题 = 该会话**首条提问**，超过 20 个字截断加 `…`；无提问时为「新会话」 |
  | lastPrompt | 该会话**最后一轮**的提问 |
  | lastTime | 该会话最后对话时间（`yyyy-MM-dd HH:mm:ss`） |
  | turnCount | 该会话的轮次数（= 该 chatId 在 chat_history 的行数） |

- 出参示例：
```json
{
  "data": [
    {"chatId": "7918c17ea05702d2321c8e84bca95b4a", "title": "帮我查询周杰伦的歌曲，并创建一个收藏夹，…", "lastPrompt": "帮我查询周杰伦的歌曲，并创建一个收藏夹，名称为周杰伦，把查询到的歌曲添加到周杰伦收藏夹中", "lastTime": "2026-12-29 23:05:41", "turnCount": 1},
    {"chatId": "chat-verif-001", "title": "你好", "lastPrompt": "你好", "lastTime": "2026-12-29 20:12:39", "turnCount": 2}
  ],
  "status": "SUCCESS",
  "msg": null,
  "total": 21,
  "token": null
}
```

### 3. 会话详情（某个会话 id 的多轮对话）
- 接口：`GET /service/agent/getChatHistoryDetail`
- 作用：返回某个 `chatId` 下的多轮对话，**按时间正序**（`create_time ASC, id ASC`，同一秒多轮用 id 兜底），分页
- 入参：`X-User-Id`（Header）+ Query：`chatId`（必填）、`pageNum`（默认 1）、`pageSize`（默认 20，最大 100）
- 数据范围：只查当前用户 `tenant_id = 'music'`；`chatId` 不属于当前用户时返回空列表（`total = 0`）
- 出参：ResultEntity，`data` 为该会话的对话轮次列表，`total` 为该会话轮次数
- 分页说明：按时间正序分页，第 1 页是最早的几轮；前端如需「最新在前」自行倒序或先取最后一页
- 字段：

  | 字段 | 说明 |
  |------|------|
  | id | 记录 id |
  | userId | 用户 id |
  | files | 附件 |
  | chatId | 会话 id |
  | prompt | 该轮提问 |
  | content | 该轮回复内容（可能包含 `<think>` 标签和 `<music>` 标签，按 `<music>` 拆段渲染） |
  | modelId | 模型 id |
  | createTime | 该轮时间（`yyyy-MM-dd HH:mm:ss`） |

- 出参示例：
```json
{
  "data": [
    {"id": 586, "userId": "uuid", "files": null, "chatId": "chat-verif-001", "prompt": "你好", "content": "你好！我是你的音乐助手。…", "modelId": "deepseek-v4-flash", "createTime": "2026-12-29 20:12:39"},
    {"id": 587, "userId": "uuid", "files": null, "chatId": "chat-verif-001", "prompt": "你好", "content": "你好！我是你的音乐助手。…", "modelId": "deepseek-v4-flash", "createTime": "2026-12-29 20:12:45"}
  ],
  "status": "SUCCESS",
  "msg": null,
  "total": 2,
  "token": null
}
```

> 说明：旧的 `getChatHistory`（不分会话、按消息条数分页返回全部行）已删除，改用上面两个接口。
> `chat_history` 的索引（`idx_chat_history_user_tenant_chat_time`、`idx_chat_history_user_tenant_time`）见仓库根目录 `chat_history_index.sql`。

## <music> 标签（音乐列表数据）

智能体识别到音乐查询意图、并执行 SQL 查询之后，会把**查询结果**以 JSON 列表形式追加在回答末尾，供前端解析后生成音乐列表：

```
为您找到以下音乐：
1. 《稻香》 - 周杰伦 ...
<music>[{"id":1791,"songName":"笑傲江湖","authorName":"周杰伦","albumName":"中国新歌声","cover":"/static/music/images/x.jpg","playUrl":"http://.../x.mp3","label":"流行,经典"},{"id":1792,...}]</music>
```

- 位置：回答文本之后（位于结束标记 `[completed]` 之前）
- **展示方式（前端）**：前端解析 `<music>` 标签里的 JSON 数组，**渲染成表格**（列：序号 / 歌曲名称 / 歌手），点击表格某一行播放该歌曲；
  `<music>` 标签内容（JSON 字段）保持不变；因此**模型正文不再逐条罗列歌曲清单**，只做 1~2 句总结，所有查询 music 表的结果都走这个表格展示
- 查询 SQL 对**下划线字段统一起驼峰别名**（如 `song_name AS songName`、`play_url AS playUrl`），因此查询结果与标签里的字段本身就是驼峰写法
- 字段为 **camelCase**，与音乐模块接口（getMusicList 等）返回的音乐对象保持一致，前端可复用同一个类型：
  | 字段 | 说明 |
  |------|------|
  | id | 音乐 id |
  | songName | 歌名 |
  | authorName | 歌手 |
  | albumName | 专辑 |
  | cover | 封面地址 |
  | playUrl | 播放地址 |
  | label | 标签（逗号分隔） |
- **查询不到数据时不输出该标签**（此时回答文本为无结果提示，前端不应渲染音乐列表）
- 该标签随回答一起写入会话历史（聊天记录里同样可解析出音乐列表）

## 多工具调用（ReAct：原生 tool calling）

一句话里可以**连续调用多个工具**，例如：

> 「帮我创建一个 dj 收藏夹，并且把查询 dj 歌曲，把这些 dj 歌曲添加到 dj 收藏夹」
> → 1) `createFavoriteDirectory("dj")` → 2) `queryMusic("dj")` → 3) `addMusicToFavorite()`

两端都用「大模型**原生 tool calling** + 自动多步循环」，工具清单与语义保持一致：

| 端 | 实现 | 说明 |
|----|------|------|
| FastAPI | langgraph ReAct：`agent/graph/react_agent.py`（编排：`bind_tools` + `ToolNode` + `StateGraph`，依赖 `requirements.txt` 里的 `langgraph==1.2.11`）+ `agent/graph/react_context.py`（上下文）+ `agent/tools/music_tool.py`（7 个音乐工具）+ `agent/tools/pay_tool.py`（6 个会员/单曲购买工具） | 图：`agent → tools → agent …` 直到模型不再发 tool_calls；步数上限 `MAX_TOOL_STEPS = 5`，达到后不再绑工具强制收尾；**模型不支持 tool calling 时直接返回「当前模型不支持工具调用」提示，不再回落旧路径** |
| Spring | Spring AI 原生 tool calling：`AgentMusicTool`（6 个音乐 `@Tool`）+ `AgentPayTool`（6 个会员/单曲购买 `@Tool`），共用 `AgentToolContext`（上下文/进度），`AgentUtils.handleToolIntent` 里 `chatClient.prompt().tools(musicTools, payTools)` | `ChatModel` 内部自动循环（模型 → 执行 tool_calls → 结果回填模型 …）直到模型不再调用工具；1.1.x 没有内置步数上限，靠提示词（最多 5 步）约束 |

> 模型要求：必须是支持 tool calling 的模型（`chat_model` 表里如 `qwen3.5:9b` / `qwen3.8:27b` / `llama3.1:8b` / `deepseek-v4-flash` / `qwen-plus`）。

### 可用工具

| 工具名 | 作用 | 参数 |
|--------|------|------|
| queryMusic | 按关键词模糊查歌（歌曲名 / 歌手名 / 专辑名 / 标签 / 分类） | `keyword`（必填）、`limit`（默认 10，最大 20） |
| searchMusicBySqlCondition | 用 SQL WHERE 条件精确查歌（播放量、发布时间、分类子查询、我收藏/点赞的歌等） | `sqlCondition`（只写 WHERE，服务端只读白名单校验）、`keyword`（配合 `:keyword` 占位符）、`limit`；**仅 FastAPI**（Spring 的复杂查询仍走 NL2SQL 分支） |
| createFavoriteDirectory | 创建收藏夹（已存在会提示） | `name` |
| addMusicToFavorite | 把歌曲加入收藏夹 | `favoriteName`（可省略）、`songName` / `authorName` / `albumName`（可选，模糊匹配）、`musicIds`（可省略） |
| deleteFavoriteDirectory | 删除收藏夹（连同其中歌曲一起删除） | `name` |
| renameFavoriteDirectory | 重命名收藏夹 | `oldName`、`newName` |
| shareMusicToCircle | 把歌曲分享到音乐圈 | `songName` / `authorName` / `musicIds`（可省略）、`content`（可选）、`permission`（可选，默认 1） |
| queryVipPackages | 查询上架会员套餐（名称 / 现价 / 原价 / 有效天数 / 权益） | 无 | 复用 pay 模块 `getVipPackageList` |
| getUserVipInfo | 查询当前用户会员状态（是否会员 / 到期时间 / 最近套餐） | 无 | 复用 pay 模块 `getUserVipInfo` |
| createVipOrder | 购买套餐下单；**`confirmed=false` 只返回确认话术、不下单**，用户确认后 `confirmed=true` 才真正下单 | `packageId` / `packageName`（二选一）、`confirmed`（默认 false） | 复用 pay 模块 `createVipOrder` |
| payVipOrder | 支付订单（mock）；**`confirmed=false` 只返回支付确认话术**，用户确认后 `confirmed=true` 才真正支付 | `orderNo`（可省略，用刚创建的订单）、`confirmed`（默认 false） | 复用 pay 模块 `payVipOrder` |
| createMusicOrder | 购买单曲下单（**永久有效**）；**`confirmed=false` 只返回确认话术、不下单**，用户确认后 `confirmed=true` 才真正下单 | `musicId` / `songName`（二选一，可省略=上一步唯一查到的歌）、`confirmed`（默认 false） | 复用 pay 模块 `getMusicSaleInfo` / `isMusicPurchased` / `createMusicOrder` |
| payMusicOrder | 支付单曲订单（mock）；**`confirmed=false` 只返回支付确认话术**，用户确认后 `confirmed=true` 才真正支付（买到永久播放权） | `orderNo`（可省略，用刚创建的单曲订单）、`confirmed`（默认 false） | 复用 pay 模块 `payMusicOrder` |

说明：

- 用户只需给**收藏夹名称 + 歌曲名/歌手名**，服务端自己把名称解析成 `favorite_id` / `music_id`。
- 删除收藏夹依赖 `music_favorite_list.favorite_id` 外键 `ON DELETE CASCADE` 级联删除收藏夹内的歌曲。
- 分享到音乐圈写 `circle` 表（`type='MUSIC'`、`relation_id = music.id`），与 circle 模块 `insertCircle` 同一张表；区别：这里直接写库，不广播 WebSocket「有一条新消息」。
- 播放地址：工具查询结果与音乐接口一致走「方案 B」掩码（非会员 + 会员歌 → `localPlayUrl = null`），`<music>` 标签里也带 `isLike` / `isFavorite`。

### 工具间数据传递（上下文变量，无需模型复述 id）

一次请求内服务端会记住：

| 上下文 | 来源 | 作用 |
|--------|------|------|
| `lastMusicIds` | 上一步 `queryMusic` / `searchMusicBySqlCondition` 的结果 | `addMusicToFavorite` / `shareMusicToCircle` 省略 `musicIds` 时自动使用 |
| `lastFavoriteName` | 上一步 `createFavoriteDirectory` / `renameFavoriteDirectory` 的名字 | `addMusicToFavorite` 省略 `favoriteName` 时自动使用 |
| `pendingVipOrder` | `createVipOrder(confirmed=false)` 写入 | 待确认的下单（5 分钟内有效；`confirmed=true` 时校验） |
| `pendingVipPay` | `payVipOrder(confirmed=false)` 写入 | 待确认的支付（5 分钟内有效；`confirmed=true` 时校验） |
| `lastVipOrder` | `createVipOrder(confirmed=true)` 成功后写入 | 刚创建的订单（`payVipOrder` 省略 `orderNo` 时使用） |
| `pendingMusicOrder` | `createMusicOrder(confirmed=false)` 写入 | 待确认的单曲下单（5 分钟内有效；`confirmed=true` 时校验 musicId 一致） |
| `pendingMusicPay` | `payMusicOrder(confirmed=false)` 写入 | 待确认的单曲支付（5 分钟内有效；`confirmed=true` 时校验订单号一致） |
| `lastMusicOrder` | `createMusicOrder(confirmed=true)` 成功后写入 | 刚创建的单曲订单（`payMusicOrder` 省略 `orderNo` 时使用） |

- 例：先 `queryMusic("dj")`，再 `addMusicToFavorite()`（**参数全省略**）→ 把刚查到的歌加进刚创建的收藏夹；
- 用户明确指名歌曲 / 歌手 / 收藏夹时，模型照原话传参，不依赖上下文。

### 会员套餐 / 购买（下单与支付都要两次确认）

会员工具复用 pay 模块（FastAPI 直接 import `PayService`；Spring 用 `PayFeignClient` 调 `pay-service`），价格/天数/订单号/到期时间以服务端返回为准，模型不能传金额。

**流程（以「帮我买季度套餐」为例）**：

```
用户：帮我买季度套餐
 → queryVipPackages（拿 id/价格/天数）+ getUserVipInfo（算续费后到期时间）
 → createVipOrder(packageName="季度套餐", confirmed=false)   ← 只写「待确认」上下文，不下单
 → 回复：确认购买「季度套餐」吗？价格 40.00 元（原价 54.00 元），有效期 90 天；
        你当前会员到期时间 2027-01-13 22:19:58，购买后到期时间 2027-04-13 22:19:58（续费叠加）。
        回复「确认」我就为你下单；回复「取消」则不购买。

用户：确认
 → createVipOrder(confirmed=true)   ← 服务端校验「待确认记录未过期 + 套餐一致 + 没有其它待支付订单」→ 真正下单
 → 回复：已为你下单：订单号 VIP...，套餐「季度套餐」，金额 40.00 元，状态：待支付。
        需要现在支付吗？

用户：现在支付
 → payVipOrder(confirmed=false)     ← 只返回支付确认话术
 → 回复：确认支付订单 VIP... 吗？（套餐 / 金额）

用户：确认支付
 → payVipOrder(confirmed=true)      ← 校验「待确认支付记录未过期 + 订单号一致」→ mock 支付
 → 回复：支付成功！会员已开通/续费，当前到期时间：2027-04-13 ...。
```

**服务端硬约束（防止模型凭空下单 / 重复下单）**：

- `createVipOrder(confirmed=false)` 只把 `pending_vip_order`（packageId / packageName / price / durationDays / ts）写进上下文，**不落单**；
- `createVipOrder(confirmed=true)` 必须校验：上下文里有 `pending_vip_order`、5 分钟内（`VIP_CONFIRM_TTL_SECONDS = 300`）、packageId 与本次请求一致；
  任一不满足直接拒绝（"还没有向用户确认过购买…" / "这次确认已经超过 5 分钟失效了…" / "用户确认的套餐与本次请求不一致…"）；
- 下单前还有两条业务校验：**永久会员**不下单（提示无需购买）；**已存在待支付订单**（`vip_order.pay_status=0`）时不再下新单，提示先去支付；
- `payVipOrder` 同理：`confirmed=false` 只写 `pending_vip_pay`（orderNo / ts），`confirmed=true` 校验未过期 + 订单号一致后才调 pay 支付；
- 套餐名称模糊匹配：精确同名 1 个 → 直接用；命中多个 → 返回候选列表让模型先问用户；命中 0 个 → 返回可选项；
- 用户说「取消 / 不买了 / 算了」→ prompt 要求不下单（上下文里的待确认记录 5 分钟后自动失效）；
- 用户确认购买后，回复里会引导「是否需要现在支付」；只下单未支付时提醒「订单待支付，可在会员中心支付」。

### 单曲购买（createMusicOrder / payMusicOrder，同样两步确认）

单曲购买同样复用 pay 模块（FastAPI `PayService`；Spring `PayFeignClient`），价格/歌名全部来自 DB（`music.price` / `music.song_name`），模型不能传金额。

```
用户：我想单独买《潮湿的心》这首歌
 → createMusicOrder(songName="潮湿的心", confirmed=false)   ← 只写 pending_music_order，不下单
 → 回复：确认购买单曲《潮湿的心》吗？歌手：Billy；价格：3.00 元；购买后永久有效…
        回复「确认」我就为你下单；回复「取消」则不购买。

用户：确认
 → createMusicOrder(confirmed=true)   ← 校验待确认记录未过期 + musicId 一致 → 调 pay.createMusicOrder
 → 回复：已为你下单：订单号 MO...，单曲《潮湿的心》，金额 3.00 元，状态：待支付。回复「确认支付」我就为你支付。

用户：确认支付
 → payMusicOrder(confirmed=false) → 确认话术（订单号/单曲/金额）
 → payMusicOrder(confirmed=true)  ← 校验未过期 + 订单号一致 → 调 pay.payMusicOrder（mock 支付）
 → 回复：支付成功！单曲《潮湿的心》已购买，永久有效，现在可以播放完整版了。
```

服务端硬约束（与会员购买同一套）：

- 有效会员不能买单曲 → 直接返回「您已是会员，可直接播放完整版，无需购买」；
- 已购（`user_music_purchase` 有记录）→「你已购买过单曲《…》，无需重复购买…」；
- 免费歌 / 未设价 → 直接说明无需购买 / 暂不支持单曲购买；
- 同一首歌已有待支付订单 → pay 模块拦截并返回「您有未支付订单（订单号）…」；
- 歌曲定位：`musicId` > `songName`（模糊；多首命中返回候选让模型确认）> 上一步唯一查询结果（`lastMusicIds` 只要 1 首）；多首则要求模型先确认是哪一首；
- 上下文里 `pending_music_order` / `pending_music_pay` / `last_music_order` 与 FastAPI 端同名字段，跨轮次持久化（Mongo `agent_context:{user_id}:{chat_id}`）。


### FastAPI 与 Spring 的路径差异

- **FastAPI**：ReAct 是**唯一**路径。旧的「两阶段判定」路径（`agent/tools/agent_tool.py` + `agent_service._legacy_chat`）已删除，
  音乐工具的写库实现（收藏夹 / 音乐圈）已合并进 `agent/tools/music_tool.py`；模型不支持 tool calling（调用抛错）时
  **不再回落**，直接回复「当前模型不支持工具调用（tool calling），无法完成这类请求。请换用支持 tool calling 的模型（如 deepseek-v4-flash、qwen-plus）后再试。」
- **Spring**：第一步 NL2SQL 判定（`action = search / tool / none`）保留；当 `action != search` 时进入原生 tool calling 多步
  （替换了原来「大模型选一个工具 → JSON 协议 → 服务端执行」的单步实现；Spring 侧音乐工具的写库实现仍在 `AgentMusicTool` 里，直接作为 `@Tool` 方法暴露；会员工具在同包 `AgentPayTool`）。
- 与音乐完全无关的请求：不调用工具，直接回复固定文案
  > 抱歉，我只能回答与音乐相关的问题。请尝试询问关于歌曲、歌手、专辑或音乐标签的问题。

### 一次多步调用示例

用户：`帮我创建一个dj收藏夹，并且把查询dj歌曲，把这些dj歌曲添加到dj收藏夹`

```
1. createFavoriteDirectory(name="dj")   -> 已为你创建收藏夹「dj」。
2. queryMusic(keyword="dj", limit=10)   -> 找到 10 首歌：…（结果记入上下文 lastMusicIds）
3. addMusicToFavorite()                 -> 已将 10 首歌曲添加到收藏夹「dj」。
                                           （favoriteName / musicIds 省略，自动用上一步的收藏夹和歌曲）
回答：已创建收藏夹「dj」→ 查询到 10 首 → 已全部加入收藏夹
末尾自动追加 <music>[...]</music>（服务端按最后一次查询结果确定性生成，最多 10 首）
```

### 流式反馈（工具调用过程可见）

多步工具调用执行时，响应流先返回**进度文本**，再返回**最终回答**（前端按普通流式文本展示即可）：

```
正在调用工具：createFavoriteDirectory
· createFavoriteDirectory → 已为你创建收藏夹「dj」。
正在调用工具：queryMusic
· queryMusic → 找到 10 首歌（歌曲清单见下方表格）
正在调用工具：addMusicToFavorite
· addMusicToFavorite → 已把 10 首 添加到收藏夹「dj」（新增 10 首）
最终回答：已创建收藏夹「dj」→ 查询到 10 首 → 已全部加入收藏夹
<music>[...]</music>（前端渲染成表格：序号 / 歌曲名称 / 歌手）
```

- 进度行格式固定：`正在调用工具：<工具名>`、`· <工具名> → <结果摘要（≤200 字）>`
- 进度行**不属于最终回答**：不写入会话历史（MongoDB 会话记忆、MySQL `chat_history` 里保存的都是纯最终回答；
  FastAPI 只保存最终回答，Spring 在落库前按前缀把进度行过滤掉）
- `[completed]` 仍然只在整个响应（最终回答）结束时发送一次

### 跨轮次工具上下文（「刚才那些歌」跨轮次也能用）

一次请求内的工具上下文（`lastMusicIds` / `lastFavoriteName`）在本轮结束时**持久化到 MongoDB**，
下一轮同一 `user_id + chatId` 的请求开始时自动恢复：

| 端 | 文档 _id | 字段 |
|----|----------|------|
| FastAPI / Spring（一致） | `agent_context:{user_id}:{chat_id}` | `last_music_ids`、`last_favorite_name`、`update_time`（复用 `chat_memory` 集合的 180 天 TTL） |

因此「帮我查一下周杰伦的歌」→（下一轮）「把这些歌加到 xx 收藏夹」可以跨轮次工作，模型不用复述 id。

### 异常与回落规则（避免重复执行）

| 场景 | FastAPI | Spring |
|------|---------|--------|
| 模型不支持 tool calling / 尚未执行任何工具就异常 | 不回落旧路径：模型不支持 tool calling → 「当前模型不支持工具调用（tool calling），无法完成这类请求。请换用支持 tool calling 的模型（如 deepseek-v4-flash、qwen-plus）后再试。」；其它异常 → 「抱歉，处理请求时出现异常，请稍后重试。」 | 不回落旧路径，返回统一提示 |
| **已执行过工具**后中途异常 | **不再重试**（否则创建/添加等写操作会被重复执行一遍），回复「抱歉，本次操作处理过程中出现异常，已经执行的部分可能已生效，请先刷新确认后再重试。」 | 返回同一句提示 |
| 与音乐无关 | 不调用工具，回复「只能回答与音乐相关的问题…」 | 同左 |

### SQL 条件校验规则（`searchMusicBySqlCondition` / 智能搜索共用）

FastAPI `common/services/llm_service.py` 的 `validate_sql_condition` 与 Spring `music/utils/SqlConditionValidator.validate` 规则一致：

- 关键字按**整词**匹配（`\b` 边界），且先剥离单/双引号字符串字面量 →
  `mc.create_time >= '2020-01-01'`、`mc.update_time`、`music.is_deleted`、`LIKE '%Call Me%'` 都能通过（不再被 `CREATE/UPDATE` 误伤）
- 禁止词：`insert / update / delete / drop / truncate / alter / create / replace / rename / grant / revoke / load_file / outfile / dumpfile / information_schema / procedure / call / handler / union / into / lock / set / use / show / do / sleep / benchmark`
- **`UNION` 整词一律禁止**（旧实现只拦 `union select`，`union all select` 可绕过 → 已修）
- 禁止分号（多语句）、`--` / `/*` / `#` 注释、`@@`、`user() / version() / database() / schema() / load_file()` 等系统函数、`xxx.` 系统库访问
- `FROM` / `JOIN` 后的表名必须在**严格白名单**内：`music`、`music_like`、`music_favorite_list`、`music_favorite_directory`、`music_category`、`music_category_relation`、`music_record`、`music_play_stat`、`music_user_play_stat`、`music_category_play_stat`、`music_user_category_play_stat`
  （旧实现放行任意 `music*` 前缀表，现在严格按名单）
- 条件长度 ≤ 2000 字符

### LLM 观测日志（ReAct 路径）

- FastAPI（`agent/graph/react_agent.py` + `agent/tools/{music,pay}_tool.py` → `agent/services/llm_logger.py`）：每一步打印
  `▶ [AgentLLM] 调用大模型  stage=react_agent.agent_node`（参数 `step / tools_bound / 工具清单` + 完整 messages）、
  `◀ [AgentLLM] 模型返回  stage=react_agent.agent_node`（含 `tool_calls`、token 用量、耗时），
  以及每个工具结果 `[agent-react] 工具结果 <工具名>: <摘要>`
- Spring（`AgentUtils.handleToolIntent` + `AgentMusicTool` / `AgentPayTool`）：打印 `进入工具调用阶段… prompt / 上一轮上下文`、
  `原生工具调用结束（<耗时>ms，实际执行工具 N 次）`、每个工具 `正在调用工具：xxx` / `· xxx → 结果`

## 涉及的表结构

> Spring 侧的表内字段：因为 agent 流程未查询点赞/收藏状态，标签内不含 `isLike`/`isFavorite`。

> 数据库：MySQL `127.0.0.1:3306/play`（root）。以下为本模块接口读写涉及的表结构。

### 1. chat_model

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | varchar(32) | 否 | 主键 | 主键 |
| company_id | varchar(32) | 否 |  | 企业id |
| type | varchar(255) | 是 |  | 大模型类型，ollama本地大模型/deepseek/tongyi在线大模型 |
| api_key | varchar(255) | 是 |  | 在线大模型的api_key,ollama本地大模型则为空 |
| model_name | varchar(255) | 是 |  | 模型名称 |
| base_url | varchar(255) | 是 |  | 大模型api路径 |
| disabled | int | 是 |  | 是否禁用，0/1 |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |
| created_by | varchar(255) | 是 |  | 创建人 |

### 2. chat_history（ai会话记录）

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 | 主键 |
| user_id | varchar(64) | 是 |  | 用户id |
| tenant_id | varchar(255) | 是 |  | 租户id |
| model_id | varchar(64) | 是 |  | 模型名称 |
| files | varchar(1000) | 是 |  | 文件 |
| chat_id | varchar(128) | 是 |  | 会话id |
| prompt | varchar(10000) | 是 |  | 用户提示词 |
| system_prompt | text | 是 |  | 系统提示词 |
| think_content | text | 是 |  | 思考内容 |
| response_content | text | 是 |  | 正文 |
| content | text | 是 |  | 回复内容 |
| create_time | datetime | 是 |  | 创建时间 |

