# agent 智能体模块接口文档

> 服务名：agent-service | 端口：3010 | 路径前缀：/service/agent

## 概述

智能体模块：AI 智能体对话（HTTP 流式 / WebSocket 流式）+ 聊天历史查询。

## 鉴权

均需 token（WebSocket 通过 `?token=` 参数，HTTP 通过 `Authorization` 头，网关注入 `X-User-Id`）。

## 接口总览

| 方法 | 接口 | 作用 | 鉴权 |
|------|------|------|------|
| POST | /service/agent/chat | 智能体对话（HTTP 流式） | 需 |
| GET | /service/agent/getChatHistory | 分页聊天历史 | 需 |
| WS | /service/agent/ws/chat | WebSocket 智能体对话 | 需（token 参数） |

## 接口详情

### 1. HTTP 流式智能体对话
- 接口：`POST /service/agent/chat`（`produces = text/html;charset=utf-8`，返回 `Flux<String>` 流式）
- 作用：HTTP 流式方式与智能体对话；**入参与 WebSocket 接口的消息完全一致**（prompt、chatId、modelId、showThink、type、language），只是用户身份从握手头/查询参数改为网关透传的 `X-User-Id` 头；与 WebSocket 共用 `IAgentService.chatWithWebSocketHandling` 同一套逻辑（MongoDB 会话记忆 + MySQL chat_history 双写）
- 入参：`X-User-Id`（Header）+ Body（AgentParamsEntity：`prompt`、`chatId`、`modelId`、`showThink`、`type`、`language`）
- 出参：流式文本（非 ResultEntity）
- 出参示例：
（流式文本，非 ResultEntity）示例输出：`用户想查询歌手为周杰伦的歌曲\n\n1. 《稻香》 - 周杰伦 ...`

### 2. 分页聊天历史
- 接口：`GET /service/agent/getChatHistory`
- 作用：查询当前用户的智能体聊天历史
- 入参：`X-User-Id`（Header）+ Query：`pageNum`、`pageSize`
- 出参：ResultEntity，data 为历史列表，`total` 为总数
- 出参示例：
```json
{
  "data": [{"id":1,"userId":"uuid","chatId":"chat-xxx","modelId":"deepseek-chat","prompt":"你好","responseContent":"你好！有什么可以帮你？","createTime":"2024-01-01 12:00:00"}],
  "status": "SUCCESS",
  "msg": null,
  "total": 100,
  "token": null
}
```

### 3. WebSocket 智能体对话
- 接口：`WS /service/agent/ws/chat`
- 作用：WebSocket 方式智能体对话（流式）
- 入参：`?token=<token>`（查询参数，网关注入 `X-User-Id`）；消息体通过 send 发送（JSON：prompt、chatId、modelId、showThink、type、language）
- 出参：流式文本消息，结束时发送 `[DONE]` 结束标记
- 出参示例：
（流式文本，非 ResultEntity）示例输出：`你好！我是 AI 助手。`

## <music> 标签（音乐列表数据）

智能体识别到音乐查询意图、并执行 SQL 查询之后，会把**查询结果**以 JSON 列表形式追加在回答末尾，供前端解析后生成音乐列表：

```
为您找到以下音乐：
1. 《稻香》 - 周杰伦 ...
<music>[{"id":1791,"songName":"笑傲江湖","authorName":"周杰伦","albumName":"中国新歌声","cover":"/static/music/images/x.jpg","playUrl":"http://.../x.mp3","label":"流行,经典"},{"id":1792,...}]</music>
```

- 位置：回答文本之后（HTTP 流式响应里位于结束标记 `[completed]` 之前；WebSocket 同样是最后一段）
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
| FastAPI | langgraph ReAct：`agent/graph/react_agent.py`（`bind_tools` + `ToolNode` + `StateGraph`） | 图：`agent → tools → agent …` 直到模型不再发 tool_calls；步数上限 `MAX_TOOL_STEPS = 5`，达到后不再绑工具强制收尾；**模型不支持 tool calling 或图执行异常时自动回落到旧的「两阶段判定」路径** |
| Spring | Spring AI 原生 tool calling：`AgentNativeTools`（`@Tool` 方法）+ `AgentUtils.handleToolIntent` 里 `chatClient.prompt().tools(tools)` | `ChatModel` 内部自动循环（模型 → 执行 tool_calls → 结果回填模型 …）直到模型不再调用工具；1.1.x 没有内置步数上限，靠提示词（最多 5 步）约束 |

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

- 例：先 `queryMusic("dj")`，再 `addMusicToFavorite()`（**参数全省略**）→ 把刚查到的歌加进刚创建的收藏夹；
- 用户明确指名歌曲 / 歌手 / 收藏夹时，模型照原话传参，不依赖上下文。

### 与旧的「两阶段判定」的关系

- **FastAPI**：ReAct 是主路径。模型不支持 tool calling（调用抛错）或图执行异常时，自动回落到旧路径
  （`_extract_music_intent` 生成 SQL → `_handle_tool_intent` 选**一个**工具执行）。
- **Spring**：第一步 NL2SQL 判定（`action = search / tool / none`）保留；当 `action != search` 时进入原生 tool calling 多步
  （替换了原来「大模型选一个工具 → JSON 协议 → 服务端执行」的单步实现，`AgentMusicTool` 里的工具实现仍是同一份，被 `AgentNativeTools` 复用）。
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

