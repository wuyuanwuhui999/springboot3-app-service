# music 音乐模块接口文档

> 服务名：music-service | 端口：3002 | 路径前缀：/service/music

## 概述

音乐模块：关键词推荐、分类、列表、歌手、收藏歌手、播放记录、点赞、搜索、歌手分类、收藏夹。

## 鉴权

大部分接口需 token（网关注入 `X-User-Id`）；`getKeywordMusic`、`getMusicCategory`、`getMusicAuthorCategory` 无需用户信息。

## 接口总览

| 方法 | 接口 | 作用 | 鉴权 |
|------|------|------|------|
| GET | /service/music/getKeywordMusic | 搜索框默认推荐音乐 | 否 |
| GET | /service/music/getMusicCategory | 音乐分类（music_category 表） | 否 |
| GET | /service/music/getMusicListByCategoryId | 按分类取音乐列表（music_category_relation + music） | 需 |
| GET | /service/music/getMusicAuthorListByCategoryId | 按分类取歌手 | 需 |
| GET | /service/music/getMusicListByAuthorId | 按歌手取专辑 | 需 |
| GET | /service/music/getFavoriteAuthor | 收藏的歌手 | 需 |
| POST | /service/music/insertFavoriteAuthor/{authorId} | 收藏歌手 | 需 |
| DELETE | /service/music/deleteFavoriteAuthor/{authorId} | 取消收藏歌手 | 需 |
| GET | /service/music/getMusicRecord | 播放记录 | 需 |
| POST | /service/music/insertMusicRecord | 插入播放记录 | 需 |
| POST | /service/music/insertMusicLike/{id} | 点赞音乐 | 需 |
| DELETE | /service/music/deleteMusicLike/{id} | 取消点赞音乐 | 需 |
| GET | /service/music/getMusicLike | 点赞的音乐 | 需 |
| GET | /service/music/searchMusic | 搜索音乐 | 需 |
| GET | /service/music/queryMusic | 多条件查询音乐 | 否 |
| GET | /service/music/getMusicAuthorCategory | 歌手分类 | 否 |
| GET | /service/music/getFavoriteDirectory | 收藏夹列表 | 需 |
| POST | /service/music/insertFavoriteDirectory | 创建收藏夹 | 需 |
| DELETE | /service/music/deleteFavoriteDirectory/{favoriteId} | 删除收藏夹 | 需 |
| GET | /service/music/getMusicListByFavoriteId | 收藏夹音乐 | 需 |
| PUT | /service/music/updateFavoriteDirectory | 更新收藏夹名称 | 需 |
| GET | /service/music/isMusicFavorite/{musicId} | 是否已收藏 | 需 |
| POST | /service/music/insertMusicFavorite/{musicId} | 添加到收藏夹 | 需 |
| GET | /service/music/getRecommendMusic | 猜你喜欢（前5条） | 需 |
| GET | /service/music/getMusicDetail | 歌曲详情（按歌曲 id 取播放地址，按会员身份下发完整地址/试听地址） | 需 |
| GET | /service/music/getUserVipInfo | 查询当前用户最近一次会员情况（套餐/到期时间/是否会员/是否过期） | 需 |
| GET | /service/music/getVipPackageList | 查询会员套餐列表（月度/季度/年度套餐） | 否 |
| POST | /service/music/createVipOrder | 创建会员订单（待支付，返回 orderNo） | 需 |
| POST | /service/music/payVipOrder | 支付会员订单（mock 支付）并开通/续费会员 | 需 |

## 接口详情

### 1. 搜索框默认推荐音乐
- 接口：`GET /service/music/getKeywordMusic`
- 入参：无
- 出参：ResultEntity，data 为音乐列表
- 出参示例：
```json
{
  "data": {"id":1,"songName":"晴天","authorId":"6051570","authorName":"周杰伦","albumName":"叶惠美","cover":"https://example.com/cover.jpg","label":"流行,伤感","isHot":1,"isLike":0},
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 2. 音乐分类
- 接口：`GET /service/music/getMusicCategory`
- 入参：无
- 说明：查询 `music_category` 表（歌曲分类名称表），**排除 `classify = '专题歌曲'` 的分类**，其余按 `id` 升序返回；`classify` 为大分类、`category` 为小分类、`img` 为类型图片。缓存 key：`musicCategory`
- 出参：ResultEntity，data 为分类列表
- 出参示例：
```json
{
  "data": [{"id":68,"img":"/static/music/images/20130807185439172736.png","category":"酷狗飙升榜","classify":"热门榜单","createTime":"2026-10-11 11:18:07","updateTime":"2026-10-11 11:18:07"}],
  "status": "SUCCESS",
  "msg": null,
  "total": 33,
  "token": null
}
```

### 3. 按分类取音乐列表
- 接口：`GET /service/music/getMusicListByCategoryId`
- 入参：`X-User-Id`（Header）+ Query：`categoryId`、`pageNum`、`pageSize`、`isRedis`（默认 0）
- 说明：从 `music_category_relation` 表按 `category_id` 取出 `music_id`，再关联 `music` 表查音乐详情（只取 `local_play_url` 不为空的歌曲），并 LEFT JOIN `music_like` 得到当前用户的点赞状态 `isLike`
- 排序：LEFT JOIN `music_play_stat`（`music_play_stat.music_id = music.id`），先按 `play_count` **降序**，再按 `music.create_time` **升序**；没有统计行的歌曲按 0 次播放处理
- 出参：ResultEntity，data 为音乐列表，`total` 为总数
- 出参示例：
```json
{
  "data": [{"id":1,"songName":"晴天","authorId":"6051570","authorName":"周杰伦","albumName":"叶惠美","cover":"https://example.com/cover.jpg","label":"流行,伤感","isHot":1,"isLike":0}],
  "status": "SUCCESS",
  "msg": null,
  "total": 100,
  "token": null
}
```

### 4. 按分类取歌手
- 接口：`GET /service/music/getMusicAuthorListByCategoryId`
- 入参：`X-User-Id`（Header）+ Query：`categoryId`、`pageNum`、`pageSize`
- 出参：ResultEntity，data 为歌手列表
- 出参示例：
```json
{
  "data": [{"id":1,"authorId":6051570,"authorName":"周杰伦","avatar":"https://example.com/avatar.jpg","categoryId":1,"rank":1,"isLike":0}],
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 5. 按歌手取专辑
- 接口：`GET /service/music/getMusicListByAuthorId`
- 入参：`X-User-Id`（Header）+ Query：`authorId`（可选）、`authorName`（可选）、`pageNum`、`pageSize`
- 出参：ResultEntity，data 为音乐列表
- 出参示例：
```json
{
  "data": [{"id":1,"songName":"晴天","authorId":"6051570","authorName":"周杰伦","albumName":"叶惠美","cover":"https://example.com/cover.jpg","label":"流行,伤感","isHot":1,"isLike":0}],
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 6. 收藏的歌手
- 接口：`GET /service/music/getFavoriteAuthor`
- 入参：`X-User-Id`（Header）+ Query：`pageNum`、`pageSize`
- 出参：ResultEntity，data 为歌手列表
- 出参示例：
```json
{
  "data": [{"id":1,"authorId":6051570,"authorName":"周杰伦","avatar":"https://example.com/avatar.jpg","categoryId":1,"rank":1,"isLike":0}],
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 7. 收藏歌手
- 接口：`POST /service/music/insertFavoriteAuthor/{authorId}`
- 入参：`X-User-Id`（Header）+ Path：`authorId`
- 出参：ResultEntity
- 出参示例：
```json
{
  "data": 1,
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 8. 取消收藏歌手
- 接口：`DELETE /service/music/deleteFavoriteAuthor/{authorId}`
- 入参：`X-User-Id`（Header）+ Path：`authorId`
- 出参：ResultEntity
- 出参示例：
```json
{
  "data": null,
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 9. 播放记录
- 接口：`GET /service/music/getMusicRecord`
- 入参：`X-User-Id`（Header）+ Query：`startDate`（可选）、`endDate`（可选）、`pageNum`、`pageSize`
- 说明：查询**用户播放统计表 `music_user_play_stat`**（每用户每首歌一行）关联 `music` 表，统计表的 `play_count` 即返回的 `times`（该用户听过这首歌的次数）；天然按音乐去重，按 `last_play_time` 最近播放时间倒序；`startDate`/`endDate` 作用在 `last_play_time` 上（列表与 total 用同一套条件）
- 出参：ResultEntity，data 为音乐列表（音乐详情 + `times` 播放次数）
- 出参示例：
```json
{
  "data": [{"id":1,"musicId":1,"userId":"uuid","platform":"app","version":"1.0.0","device":"iPhone","times":3}],
  "status": "SUCCESS",
  "msg": null,
  "total": 100,
  "token": null
}
```

### 10. 插入播放记录
- 接口：`POST /service/music/insertMusicRecord`
- 入参：`X-User-Id`（Header）+ Body（MusicRecordEntity：`platform`、`device`、`version`、`musicId`）
- 出参：ResultEntity
- 出参示例：
```json
{
  "data": 1,
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 11. 点赞音乐
- 接口：`POST /service/music/insertMusicLike/{id}`
- 入参：`X-User-Id`（Header）+ Path：`id`（音乐 ID）
- 出参：ResultEntity
- 出参示例：
```json
{
  "data": null,
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 12. 取消点赞音乐
- 接口：`DELETE /service/music/deleteMusicLike/{id}`
- 入参：`X-User-Id`（Header）+ Path：`id`
- 出参：ResultEntity
- 出参示例：
```json
{
  "data": null,
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 13. 点赞的音乐
- 接口：`GET /service/music/getMusicLike`
- 入参：`X-User-Id`（Header）+ Query：`pageNum`、`pageSize`
- 出参：ResultEntity，data 为音乐列表
- 出参示例：
```json
{
  "data": [{"id":1,"songName":"晴天","authorId":"6051570","authorName":"周杰伦","albumName":"叶惠美","cover":"https://example.com/cover.jpg","label":"流行,伤感","isHot":1,"isLike":0}],
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 14. 搜索音乐
- 接口：`GET /service/music/searchMusic`
- 入参：`X-User-Id`（Header）+ Query：`keyword`、`pageNum`、`pageSize`
- 出参：ResultEntity，data 为音乐列表
- 排序：LEFT JOIN `music_play_stat`（`music_play_stat.music_id = music.id`），先按 `play_count` **降序**，再按 `music.create_time` **升序**；没有统计行的歌曲按 0 次播放处理
- 出参示例：
```json
{
  "data": [{"id":1,"songName":"晴天","authorId":"6051570","authorName":"周杰伦","albumName":"叶惠美","cover":"https://example.com/cover.jpg","label":"流行,伤感","isHot":1,"isLike":0}],
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

- 入参（智能搜索）：`searchMode=smart` 时还要传 `modelId`（`chat_model` 表的模型ID）；**不需要 `searchId`**（SQL 缓存按 keyword 维度命中）
- 搜索模式：
  - `normal`（默认）：完全保持原逻辑，`song_name / author_name / album_name` 模糊匹配
  - `smart`：调用大模型把关键词转成 SQL 条件后执行；**任何一步异常都会自动降级回 `normal`**，并在 `msg` 里说明
- 智能搜索流程：按 `keyword` 查缓存 → 命中则复用；未命中原生（LLM）→ 校验（只读白名单）→ 存表 → 分页执行
  - 复用：`music_search_sql` 表按 `keyword` + `userId` 唯一；命中就直接用已保存的 `sql_condition`，仅在 SQL 外层加 `LIMIT/OFFSET` 分页（`msg = 智能搜索：复用已保存的查询条件`），**同一关键词翻多少页都只调一次大模型**
  - 落库内容：`music_search_sql.sql_condition` 存 WHERE 条件（执行时仍由 `music_sql_builder` 拼装 SELECT/JOIN/ORDER/LIMIT），`full_sql` 同时存一份拼装后的完整 SQL（SELECT+JOIN+WHERE+ORDER，不含 LIMIT），方便直接在库里看最终语句
  - 生成：按 `modelId` 取模型配置调用大模型；**用的是「智能搜索专用提示词」**——只有 `action = search / none`，不含 agent 模块的工具调用（`action = tool`，收藏夹/分享等）规则与示例，避免搜索场景下模型输出工具意图
  - 校验：禁止分号/注释/`INSERT/UPDATE/DELETE/DROP` 等；只允许 `music`、`music_like`、`music_favorite_list`、`music_category`、`music_category_relation`；值一律走 `:keyword` / `:user_id` 绑定
  - 执行：`music_play_stat.play_count` 降序 + `music.create_time` 升序排序，返回结构与普通搜索一致，`total` 也会返回
  - 降级：未传 `modelId`、模型不存在、未识别出查询意图、条件为空或不合法、执行失败 → 回 `normal` 搜索；执行失败时同时删除该 `keyword` 的缓存，下次重新生成

### 15. 多条件查询音乐
- 接口：`GET /service/music/queryMusic`
- 入参（Query，均可选）：`songName`、`authorName`、`albumName`、`language`、`publishStart`、`label`、`pageNum`、`pageSize`
- 出参：ResultEntity，data 为音乐列表，`total` 为总数
- 出参示例：
```json
{
  "data": [{"id":1,"songName":"晴天","authorId":"6051570","authorName":"周杰伦","albumName":"叶惠美","cover":"https://example.com/cover.jpg","label":"流行,伤感","isHot":1,"isLike":0}],
  "status": "SUCCESS",
  "msg": null,
  "total": 100,
  "token": null
}
```

### 16. 歌手分类
- 接口：`GET /service/music/getMusicAuthorCategory`
- 入参：无
- 出参：ResultEntity，data 为歌手分类列表
- 出参示例：
```json
{
  "data": [{"id":1,"categoryName":"华语","rank":1}],
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 17. 收藏夹列表
- 接口：`GET /service/music/getFavoriteDirectory`
- 入参：`X-User-Id`（Header）+ Query：`musicId`（**可不传**；不传时 `checked` 全部为 0，用于只展示收藏夹列表）
- 出参：ResultEntity，data 为收藏夹列表（含 total、checked、cover）
- 出参示例：
```json
{
  "data": [{"id":1,"name":"我的收藏","userId":"uuid","total":10,"checked":0,"cover":"https://example.com/cover.jpg"}],
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 18. 创建收藏夹
- 接口：`POST /service/music/insertFavoriteDirectory`
- 入参：`X-User-Id`（Header）+ Body（MusicFavoriteDirectoryEntity：`name`）
- 出参：ResultEntity
- 出参示例：
```json
{
  "data": {"id":1,"name":"我的收藏","userId":"uuid","total":10,"checked":0,"cover":"https://example.com/cover.jpg"},
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 19. 删除收藏夹
- 接口：`DELETE /service/music/deleteFavoriteDirectory/{favoriteId}`
- 入参：`X-User-Id`（Header）+ Path：`favoriteId`
- 出参：ResultEntity
- 出参示例：
```json
{
  "data": null,
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 20. 收藏夹音乐
- 接口：`GET /service/music/getMusicListByFavoriteId`
- 入参：`X-User-Id`（Header）+ Query：`favoriteId`（可选）、`pageNum`、`pageSize`
- 出参：ResultEntity，data 为音乐列表
- 出参示例：
```json
{
  "data": [{"id":1,"songName":"晴天","authorId":"6051570","authorName":"周杰伦","albumName":"叶惠美","cover":"https://example.com/cover.jpg","label":"流行,伤感","isHot":1,"isLike":0}],
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 21. 更新收藏夹名称
- 接口：`PUT /service/music/updateFavoriteDirectory`
- 入参：`X-User-Id`（Header）+ Body（MusicFavoriteDirectoryEntity：`id`、`name`）
- 出参：ResultEntity
- 出参示例：
```json
{
  "data": 1,
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 22. 是否已收藏
- 接口：`GET /service/music/isMusicFavorite/{musicId}`
- 入参：`X-User-Id`（Header）+ Path：`musicId`
- 出参：ResultEntity，data 为 1（已收藏）/ 0（未收藏）
- 出参示例：
```json
{
  "data": 1,
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 23. 添加到收藏夹
- 接口：`POST /service/music/insertMusicFavorite/{musicId}`
- 入参：`X-User-Id`（Header）+ Path：`musicId` + Body（List\<MusicFavoriteEntity\>，每个元素含 `favoriteId`）
- 出参：ResultEntity
- 出参示例：
```json
{
  "data": 1,
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

### 24. 猜你喜欢
- 接口：`GET /service/music/getRecommendMusic`
- 作用：根据 musicId 或 authorId 推荐音乐（前5条）。传 musicId 时按该歌曲 label（逗号分隔多标签，任一命中）推荐、排除当前歌曲，label 为空则按该歌作者推荐；传 authorId 时按作者推荐。两者互斥。
- 入参：`X-User-Id`（Header）+ Query：`musicId`（可选，与 authorId 互斥）、`authorId`（可选，与 musicId 互斥）
- 出参：ResultEntity，data 为音乐列表（前5条，含 isLike），`total` 为条数
- 出参示例：
```json
{
  "data": [{"id":1,"songName":"晴天","authorId":"6051570","authorName":"周杰伦","albumName":"叶惠美","cover":"https://example.com/cover.jpg","label":"流行,伤感","isHot":1,"isLike":0}],
  "status": "SUCCESS",
  "msg": null,
  "total": 5,
  "token": null
}
```

## 会员与试听（VIP 播放限制）

**模型**：部分歌曲需要会员才能播放完整版。相关字段在 `music` 表上：

| 字段 | 类型 | 说明 |
|------|------|------|
| need_vip | tinyint | 是否需要会员：1=会员专享 0=免费（默认 0） |
| local_play_url | varchar(255) | 本地播放地址（**完整播放地址**） |
| local_preview_url | varchar(255) | 本地试听地址（非会员播放这个） |
| duration | int | 歌曲总时长（秒），前端直接读，不用解析音频 |

**接口返回规则（B 方案：`localPlayUrl` 只在"当前用户有权播完整版"时才有值）**：

| 用户 | 歌曲 | localPlayUrl | localPreviewUrl | isPreview | needVip |
|------|------|--------------|-----------------|-----------|---------|
| 会员 | 任意 | 完整地址 | 试听地址（原样返回，可空） | 不返回 | 0 或 1 |
| 非会员 | need_vip=0（免费） | 完整地址 | 同上 | 不返回 | 0 |
| 非会员 | need_vip=1（会员） | **null** | 试听地址 | true | 1 |

前端判断：`localPlayUrl` 为空 → 播 `localPreviewUrl`（试听），并弹「开通会员」提示。

- **`playUrl`（第三方远程播放地址，可能失效）任何接口都不返回**，播放地址只用本地服务器地址（`localPlayUrl` / `localPreviewUrl`）。
- 会员判断来源：`music_user_vip` 表，`is_forever=1` 或 `expire_time > now()` 即为有效会员；无记录/已过期均按非会员处理。
- 分类列表（`getMusicListByCategoryId`）与搜索（`searchMusic`）**不返回** `localPlayUrl` / `localPreviewUrl`，播放地址统一走 `getMusicDetail`
- 覆盖接口：所有返回音乐对象的接口（搜索、按分类、按歌手、播放记录、点赞、收藏夹音乐、猜你喜欢、多条件查询、智能搜索）以及 agent 的 `<music>` 标签（`localPlayUrl` / `localPreviewUrl` 同样按会员状态下发，并带 `needVip` / `duration` / `isPreview`）。
- 列表里没有 `need_vip=1` 的歌曲时不会查会员表（零额外查询）。
- 返回里字段：`needVip`、`duration`、`localPreviewUrl`、`isPreview`。
- `duration` 由 `test/update_music_duration.py` 批量从本地音频文件（ffprobe）回填（FastAPI 项目 `test/` 目录，手动执行）。

**会员相关表**（已建）：`music_vip_package`（套餐）、`music_user_vip`（用户会员/到期时间）、`music_vip_order`（订单）。
`music_vip_song` 表与 `music.permission` 字段已删除（改用 `music` 表上的 `need_vip` / `local_preview_url`）。


### 25. 歌曲详情（播放页用）

`GET /service/music/getMusicDetail?musicId=2`

> 分类列表（`getMusicListByCategoryId`）与搜索（`searchMusic` 普通/智能）**不返回**播放地址，播放地址统一由本接口下发；
> 接口**不返回 `playUrl`**（第三方远程地址，可能失效）。所有返回音乐对象的接口都带 `duration`（秒）。

**返回规则（按会员身份）**

| 歌曲 | 用户 | localPlayUrl | localPreviewUrl | isPreview |
|------|------|--------------|-----------------|-----------|
| need_vip=0（免费） | 任意 | 完整地址 | 试听地址（可空） | 不返回 |
| need_vip=1（会员） | 有效会员（`music_user_vip`：`is_forever=1` 或 `expire_time > now()`） | 完整地址 | 试听地址（可空） | 不返回 |
| need_vip=1（会员） | 非会员 / 未登录 | **null** | 试听地址（可能为 null） | true |

前端逻辑：`localPlayUrl` 为空 → 用 `localPreviewUrl` 播放试听，并弹购买会员提示（`needVip=1 && !localPlayUrl`）。
若两个都为 null（会员歌且还没生成试听文件）→ 提示需要会员并禁用播放。

歌曲不存在时返回 `status=FAIL, msg="歌曲不存在"`。

**返回示例**

```json
{
  "data": {
    "id": 2,
    "songName": "潮湿的心",
    "authorName": "Billy",
    "cover": "/static/music/images/xxx.jpg",
    "localPlayUrl": "/static/music/kugou/2e41e3fa4fbb4c9831f08a01d1e0e86f.mp3",
    "localPreviewUrl": "/static/music/preview/2e41e3fa4fbb4c9831f08a01d1e0e86f.mp3",
    "needVip": 1,
    "duration": 262,
    "isPreview": null,
    "isLike": 0
  },
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```


### 26. 查询用户会员情况

`GET /service/music/getUserVipInfo`

返回当前登录用户**最近一次**会员情况；前端「是否会员、是否已过期、会员过期时间、过期多少天」都用这个接口
（**过期多少天由前端按 `expireTime` 与当前时间计算**，服务端不返回天数）。

**返回字段**

| 字段 | 类型 | 说明 |
|------|------|------|
| isVip | bool | 是否为有效会员（`isForever=1` 或 `expireTime > 当前时间`） |
| isExpired | bool | 是否已过期（有会员记录但 `expireTime` 已过） |
| isForever | int | 是否永久会员：1=是 0=否 |
| vipLevel | int | 会员等级（目前都是 1） |
| startTime | string? | 本段会员起始时间 |
| expireTime | string? | 会员到期时间（永久会员为 `9999-12-31 23:59:59`） |
| packageId | int? | 最近一次购买的套餐 ID（`music_vip_package.id`） |
| packageName | string? | 最近一次购买的套餐名称（月度套餐 / 季度套餐 / 年度套餐…） |
| lastOrderNo | string? | 最近一次订单号（`music_vip_order.order_no`） |

没有会员记录时：`isVip=false`、`isExpired=false`，其余字段为 `null`。

**示例（有效会员）**

```json
{
  "data": {
    "isVip": true,
    "isExpired": false,
    "isForever": 0,
    "vipLevel": 1,
    "startTime": "2026-12-14 22:19:58",
    "expireTime": "2027-01-13 22:19:58",
    "packageId": 1,
    "packageName": "月度套餐",
    "lastOrderNo": "VIP202612142219580001"
  },
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```

**示例（已过期 / 从未开通）**

```json
{"data": {"isVip": false, "isExpired": true,  "isForever": 0, "expireTime": "2026-11-01 12:00:00", "packageId": 1, "packageName": "月度套餐", "lastOrderNo": "VIP..."}, "status": "SUCCESS"}
{"data": {"isVip": false, "isExpired": false, "isForever": 0, "expireTime": null, "packageId": null, "packageName": null, "lastOrderNo": null}, "status": "SUCCESS"}
```


### 27. 查询会员套餐列表

`GET /service/music/getVipPackageList`

只返回**上架**（`status=1`）的套餐，按 `sort` 升序、`id` 升序。不依赖用户身份（无需 `X-User-Id`）。

**返回字段**

| 字段 | 类型 | 说明 |
|------|------|------|
| id | int | 套餐 ID |
| name | string | 套餐名称（月度套餐 / 季度套餐 / 年度套餐…） |
| packageType | string | `duration`=时长套餐，`forever`=永久 |
| price | number | 现价（元） |
| originalPrice | number? | 原价（划线价） |
| durationDays | int | 有效天数（永久套餐为 0） |
| description | string? | 套餐说明（一句话卖点） |
| benefit | string[]? | 权益说明（库里存 JSON 数组字符串，接口已解析成数组） |
| isRecommend | int | 是否推荐：1=推荐（前端高亮） 0=否 |
| sort | int | 排序，越小越靠前 |
| status | int | 1=上架 0=下架 |

`total` 为套餐条数。

**示例**

```json
{
  "data": [
    {
      "id": 1,
      "name": "月度套餐",
      "packageType": "duration",
      "price": 15.0,
      "originalPrice": 18.0,
      "durationDays": 30,
      "description": "30天畅听会员专享歌曲",
      "benefit": ["会员专享歌曲", "试听无限次"],
      "isRecommend": 0,
      "sort": 1,
      "status": 1
    },
    {
      "id": 2,
      "name": "季度套餐",
      "packageType": "duration",
      "price": 40.0,
      "originalPrice": 54.0,
      "durationDays": 90,
      "description": "90天畅听会员专享歌曲，更划算",
      "benefit": ["会员专享歌曲", "试听无限次", "季度特惠"],
      "isRecommend": 1,
      "sort": 2,
      "status": 1
    }
  ],
  "status": "SUCCESS",
  "msg": null,
  "total": 3,
  "token": null
}
```


### 28. 创建会员订单（下单）

`POST /service/music/createVipOrder?packageId=1`

- 只允许购买**上架**（`status=1`）的套餐；订单里存套餐名/价格/天数快照（套餐日后改价不影响历史订单）
- 本接口**只下单，不改变会员状态**；拿到 `orderNo` 后调用 `payVipOrder` 完成支付
- 订单状态：`payStatus` 0=待支付 1=已支付 2=已取消 3=已退款（**不支持退款**，不会出现 3）

**返回字段**：`orderNo`、`payStatus`(0)、`payType`(null)、`payTime`(null)、`price`、`packageId`、`packageName`、`durationDays`、
`vipStartTime`(null)、`vipExpireTime`(null)，以及与当前会员状态相关的 `isVip`／`isExpired`／`isForever`／`vipLevel`／`startTime`／`expireTime`／`lastOrderNo`。

### 29. 支付会员订单（mock 支付）并开通/续费

`POST /service/music/payVipOrder?orderNo=VIP202612162143475969`

- mock 支付：调用即成功（`payType=mock`、`payTime=now`、`transactionId=MOCK...`），同一事务里把订单改成已支付并更新 `music_user_vip`
- **续费叠加规则**：
  ```
  base       = max(now(), 当前 expire_time)
  new_expire = base + 套餐 duration_days
  ```
  - 还没过期（如剩 10 天）再买月度 30 天 → 在原到期时间上继续加 → 剩 40 天（10+30）
  - 已过期 / 首次购买 → 从现在开始算（不会把已过去的失效天数算进去）
  - 永久会员（`isForever=1`）或永久套餐（`packageType=forever`）→ 保持永久，不叠加
  - `startTime` 只在首次开通时写入，续费保持不变
- 订单表 `vip_start_time` = 本单生效起点（`base`），`vip_expire_time` = 本单生效后的到期时间，便于对账
- **幂等**：订单已支付时再调，直接返回当前状态并 `msg="订单已支付，无需重复支付"`，不会重复叠加天数（并发支付用 `SELECT ... FOR UPDATE` + `pay_status=0` 条件更新兜住）
- **不支持退款**：本项目不做退款功能
- 只能支付自己的订单，别人的订单返回 `status=FAIL, msg="订单不存在"`

**返回**：上面第 28 节的同结构字段（`payStatus=1`、`payType=mock`、`payTime`、`vipStartTime`、`vipExpireTime`
以及最新的 `isVip`／`expireTime`／`startTime`／`lastOrderNo`），`msg="支付成功，会员已开通"`。

**示例（未过期会员续费）**
```json
{
  "data": {
    "orderNo": "VIP202612162143475969",
    "payStatus": 1,
    "payType": "mock",
    "payTime": "2026-12-16 21:43:47",
    "price": 15.00,
    "packageId": 1,
    "packageName": "月度套餐",
    "durationDays": 30,
    "vipStartTime": "2027-01-14 22:19:58",
    "vipExpireTime": "2027-02-13 22:19:58",
    "isVip": true,
    "isExpired": false,
    "isForever": 0,
    "vipLevel": 1,
    "startTime": "2026-12-14 22:19:58",
    "expireTime": "2027-02-13 22:19:58",
    "lastOrderNo": "VIP202612162143475969"
  },
  "status": "SUCCESS",
  "msg": "支付成功，会员已开通",
  "total": null,
  "token": null
}
```
## 请求体实体字段

**MusicRecordEntity**

| 字段 | 类型 | 说明 |
|------|------|------|
| platform | String | 平台 |
| device | String | 设备 |
| version | String | app 版本 |
| musicId | int | 音乐 id |

**MusicFavoriteDirectoryEntity**

| 字段 | 类型 | 说明 |
|------|------|------|
| id | Long | 主键 |
| name | String | 收藏夹名称 |
| total | int | 收藏夹总歌曲数 |
| cover | String | 封面 |

**MusicFavoriteEntity**

| 字段 | 类型 | 说明 |
|------|------|------|
| favoriteId | Long | 收藏夹 id |
| musicId | Long | 音乐 id |

## 涉及的表结构

> 数据库：MySQL `127.0.0.1:3306/play`（root）。以下为本模块接口读写涉及的表结构。

### 1. music（音乐主表id）

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 | 主键 |
| album_id | int | 是 |  | 歌曲id |
| song_name | varchar(1000) | 是 |  | 歌曲名称 |
| author_id | varchar(255) | 是 |  | 歌手id |
| author_name | varchar(255) | 是 |  | 作者名称 |
| album_name | varchar(255) | 是 |  | 专辑名称 |
| version | varchar(255) | 是 |  | 版本 |
| language | varchar(255) | 是 |  | 语言 |
| publish_date | datetime(6) | 是 |  | 发布日期 |
| wide_audio_id | int | 是 |  | 宽度音频id |
| is_publish | int | 是 |  | 是否发布 |
| big_pack_id | int | 是 |  | 大型集合id |
| final_id | int | 是 |  | 最终id |
| audio_id | int | 是 |  | 音频id |
| similar_audio_id | varchar(255) | 是 |  | 相似的音乐id（多个用英文逗号分隔） |
| is_hot | int | 是 |  | 是否热门 |
| album_audio_id | int | 是 |  | 歌曲音频id |
| audio_group_id | int | 是 |  | 专辑id |
| cover | varchar(255) | 是 |  | 歌曲图片 |
| play_url | varchar(255) | 是 |  | 网络播放地址 |
| local_play_url | varchar(255) | 是 |  | 本地播放地址（完整地址） |
| local_preview_url | varchar(255) | 是 |  | 本地试听地址（非会员播放这个） |
| need_vip | tinyint | 否 |  | 是否需要会员：1=会员专享 0=免费 |
| duration | int | 否 |  | 歌曲总时长（秒） |
| source_name | varchar(255) | 是 |  | 播放源 |
| source_url | varchar(1000) | 是 |  | 播放地址 |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |
| label | varchar(255) | 是 |  | 标签 |
| lyrics | text | 是 |  | 歌词 |

### 2. music_like

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 |  主键 |
| music_id | int | 否 |  |  |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |
| user_id | varchar(255) | 是 |  | 用户id |

### 3. music_classify

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 | 主键 |
| classify_id | int | 是 |  |  |
| music_id | int | 是 |  | 歌曲id |
| audio_rank | int | 是 |  | 歌曲排名，数值越大越靠前 |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |

### 4. music_classify_relation

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 | 主键 |
| classify_name | varchar(255) | 是 |  | 标签 |
| permission | int | 是 |  | 权限 |
| classify_rank | int | 是 |  | 分类排序，数值越大越靠前 |
| cover | varchar(255) | 是 |  | 图标 |
| disabled | int | 是 |  | 是否启用 |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |

### 5. music_favorite_directory

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 | 主键id |
| name | varchar(255) | 是 |  | 收藏夹名称 |
| user_id | varchar(255) | 否 |  | 用户id |
| create_time | datetime | 否 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |

### 6. music_favorite_list

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 | 主键id |
| music_id | int | 是 |  | 音乐id |
| favorite_id | int | 是 | 索引 | 收藏夹id |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |

### 7. music_record

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 | 主键 |
| music_id | int | 是 |  | 音乐id |
| user_id | varchar(64) | 是 |  | 用户id |
| platform | varchar(255) | 是 |  | 平台 |
| device | varchar(255) | 是 |  | 设备型号 |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |
| version | varchar(255) | 是 |  | app版本 |

> 索引：`idx_user_music_time(user_id, music_id, create_time)`、`idx_music_time(music_id, create_time)`、`idx_create_time(create_time)`；`create_time` 默认 `CURRENT_TIMESTAMP`，插入时显式写入（避免历史数据 NULL 影响时间统计）。
> 播放次数统计见下方 `music_user_play_stat` / `music_play_stat`（异步双写）。

### 8. music_author_category（音乐歌手分类）

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 | 主键 |
| category_name | varchar(255) | 是 |  | 分类名称 |
| rank | int | 是 |  | 排名 |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |
| disabled | int | 是 |  | 是否禁用 0:启用，1禁用 |

### 9. music_authors（歌手表）

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 | 主键 |
| author_id | int | 是 |  | 歌手id |
| author_name | varchar(255) | 是 |  | 歌手名称 |
| category_id | int | 是 |  | 分类id |
| is_publish | int | 是 |  | 是否发布 |
| avatar | varchar(255) | 是 |  | 头像 |
| type | int | 是 |  | 类型 |
| country | varchar(255) | 是 |  | 国家 |
| birthday | varchar(255) | 是 |  | 生日 |
| identity | int | 是 |  | 身份 |
| rank | int | 是 |  | 歌手排名 |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 修改时间 |

### 10. music_author_like（用户喜欢的歌手）

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| id | int | 否 | 主键 |  主键 |
| author_id | int | 否 |  | 歌手id |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |
| user_id | varchar(255) | 是 |  | 用户id |


### 播放记录统计（异步双写）

- 播放记录接口 `insertMusicRecord`：**同步**插入 `music_record`（唯一事实来源），**异步**更新两张统计表；
  统计失败只记 warning，**不回滚播放记录**，也不影响接口返回
- 同一首歌重复播放上报几次就计几次（不做去重）
- 统计更新用原子 UPSERT（`ON DUPLICATE KEY UPDATE play_count = play_count + 1`），同时刷新
  `last_play_time` / `update_time`；`first_play_time` 只在首次写入时赋值
- 读「我听了几次」：`music_user_play_stat` 主键 `(user_id, music_id)` 直接命中，不需要扫原始表
- 搜索排名/排行榜：读 `music_play_stat.play_count`（有 `idx_play_count` 索引）
- 存量数据回填 + 建表/建索引 SQL：仓库根目录 `music_play_stat.sql`（幂等，可重复执行）

### 11. music_user_play_stat（用户播放记录统计表）

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| user_id | varchar(64) | 否 | 主键 | 用户id |
| music_id | int | 否 | 主键 | 音乐id |
| play_count | int unsigned | 否 |  | 该用户播放该歌曲的总次数 |
| first_play_time | datetime | 是 |  | 首次播放时间 |
| last_play_time | datetime | 是 |  | 最近播放时间（索引 idx_user_last） |
| create_time | datetime | 否 |  | 创建时间 |
| update_time | datetime | 否 |  | 更新时间（每次统计更新刷新） |

### 12. music_play_stat（歌曲播放记录统计表）

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| music_id | int | 否 | 主键 | 音乐id |
| play_count | bigint unsigned | 否 | 索引 | 该歌曲的播放总次数（idx_play_count，用于排名） |
| first_play_time | datetime | 是 |  | 首次播放时间 |
| last_play_time | datetime | 是 |  | 最近播放时间 |
| create_time | datetime | 否 |  | 创建时间 |
| update_time | datetime | 否 |  | 更新时间（每次统计更新刷新） |
