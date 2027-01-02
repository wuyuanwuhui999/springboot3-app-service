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
| GET | /service/music/getMusicAuthorByAuthorId | 按第三方歌手ID查歌手信息（music_authors.author_id） | 需 |
| GET | /service/music/getFavoriteAuthor | 收藏的歌手 | 需 |
| POST | /service/music/insertFavoriteAuthor/{authorId} | 收藏歌手 | 需 |
| DELETE | /service/music/deleteFavoriteAuthor/{authorId} | 取消收藏歌手 | 需 |
| GET | /service/music/getMusicRecord | 播放记录 | 需 |
| POST | /service/music/insertMusicRecord | 插入播放记录 | 需 |
| POST | /service/music/updateMusicRecordPlayDuration | 上报播放时长 | 需 |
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
| GET | /service/music/getRecommendMusic | 推荐音乐（播放热度榜，分页） | 需 |
| GET | /service/music/getMusicDetail | 歌曲详情（按歌曲 id 取播放地址，按会员身份下发完整地址/试听地址） | 需 |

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
- 返回每首歌带 `categoryId`（分类列表请求的 `categoryId`，来自 `music_category_relation`）；前端播放时把它回传给 `insertMusicRecord`，服务端据此更新类别播放统计表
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
- 入参：`X-User-Id`（Header）+ Body（MusicRecordEntity：`platform`、`device`、`version`、`musicId`、`categoryId`(可选)）
- `categoryId`：播放时所在类别的 id（前端从分类列表进来播放时带上）——**会同时写入 `music_record.category_id`**，不传则该列为 NULL 且**不写**两张类别统计表（搜索/收藏夹等场景不传）
- 出参：ResultEntity，**data 为插入的播放记录**（前端从 `data.id` 拿 `music_record.id`，播放结束 / 切歌 / 退出 App 时上报播放时长用）
- 出参示例：
```json
{
  "data": {
    "id": 12345,
    "musicId": 2,
    "categoryId": 1,
    "playDuration": 0,
    "userId": "f71d6c016fa94cd29f9db53f71ec7b62",
    "platform": "Android",
    "version": "2.5.1",
    "device": "Xiaomi11",
    "createTime": "2026-12-24 07:25:00",
    "updateTime": "2026-12-24 07:25:00"
  },
  "status": "SUCCESS",
  "msg": "播放记录添加成功",
  "total": null,
  "token": null
}
```

### 10.1 上报播放时长
- 接口：`POST /service/music/updateMusicRecordPlayDuration`
- 入参：`X-User-Id`（Header）+ Body（MusicRecordDurationEntity：`recordId`、`playDuration`）
  - `recordId`：`insertMusicRecord` 返回的 `data.id`（**必须按记录粒度上报**，同一首歌多次播放是不同 record）
  - `playDuration`：本次实际播放时长（秒，不含暂停）
- 出参：ResultEntity，data 为 `{ recordId, playDuration, addedDuration }`
- 语义：
  - **覆盖式 + 只增不减**：服务端取 `max(旧值, 新值)`；重复上报同值/更小值幂等返回（`addedDuration=0`，`msg=播放时长已是最新`），不重复统计
  - 差值 `delta = 新值 - 旧值` 会**异步**累加到 4 张统计表的 `total_play_duration`（**不动 `play_count`**）；`categoryId` 为空时只更新「用户×歌」「歌」两张表
  - 上限：`playDuration` 不超过 `music.duration`（歌曲总时长，秒），超过会被截断
  - 统计更新失败只记 warning，不回滚明细更新（与 `insertMusicRecord` 一致）
- 调用时机（前端）：**播放完成 / 切歌 / 退出 App**；播放中不需要心跳上报
- 出参示例：
```json
{
  "data": { "recordId": 12345, "playDuration": 180, "addedDuration": 180 },
  "status": "SUCCESS",
  "msg": "播放时长已更新",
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

### 24. 推荐音乐（播放热度榜）
- 接口：`GET /service/music/getRecommendMusic`
- 作用：**按播放热度推荐**——从 `music_play_stat`（播放统计表）取 `musicId`，关联 `music` 表取歌曲记录，按 `play_count` **降序**分页返回（不再是按 label/authorId 推荐）
- 入参：`X-User-Id`（Header）+ Query：`pageNum`（页码，从 1 开始，默认 1）、`pageSize`（每页数量，默认 10，上限 500）
- 排序：`music_play_stat.play_count DESC`，并列时 `music.create_time ASC`、`music.id ASC`（保证翻页不重复）
- 出参：ResultEntity，data 为音乐列表（每首含 `isLike`；**列表不返回播放地址**），`total` 为总条数（与列表同一套 JOIN 的 `COUNT(*)`）
- 说明：非会员（且未购买该单曲）访问会员歌曲（`needVip=1`）时按 B 方案掩码（`localPlayUrl=null`、`localPreviewUrl` 试听地址、`isPreview=true`）；`playUrl` 永不返回；播放地址请用 `getMusicDetail`
- 出参示例：
```json
{
  "data": [{"id":19,"songName":"曾经心痛","authorId":"6051570","authorName":"周杰伦","albumName":"叶惠美","cover":"https://example.com/cover.jpg","duration":256,"needVip":0,"isLike":1}],
  "status": "SUCCESS",
  "msg": null,
  "total": 247,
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

**接口返回规则（B 方案：`localPlayUrl` 只在"当前用户有权播完整版"时才有值；单曲购买 2026-12 新增）**：

| 用户 | 歌曲 | localPlayUrl | localPreviewUrl | isPreview | needVip |
|------|------|--------------|-----------------|-----------|---------|
| 会员 | 任意 | 完整地址 | 试听地址（原样返回，可空） | 不返回 | 0 或 1 |
| 非会员但**已购买该单曲**（`user_music_purchase`，永久有效） | need_vip=1 | 完整地址 | 试听地址（原样返回，可空） | 不返回 | 1 |
| 非会员 | need_vip=0（免费） | 完整地址 | 同上 | 不返回 | 0 |
| 非会员 | need_vip=1（未购买） | **null** | 试听地址 | true | 1 |

前端判断：`localPlayUrl` 为空 → 播 `localPreviewUrl`（试听），并弹「开通会员 / 单曲购买」提示。
用户已购买单曲后调 `getMusicDetail` 就能拿到完整 `localPlayUrl`（永久有效，不受会员到期影响）。

- **`playUrl`（第三方远程播放地址，可能失效）任何接口都不返回**，播放地址只用本地服务器地址（`localPlayUrl` / `localPreviewUrl`）。
- 会员判断来源：`user_vip` 表，`is_forever=1` 或 `expire_time > now()` 即为有效会员；无记录/已过期均按非会员处理。
- 单曲购买来源：`user_music_purchase` 表（`(user_id, music_id)` 唯一，**永久有效**）；非会员时批量查一次已购（只查列表里 need_vip=1 的歌），已购的歌曲不掩码。
- 分类列表（`getMusicListByCategoryId`）与搜索（`searchMusic`）**不返回** `localPlayUrl` / `localPreviewUrl`，播放地址统一走 `getMusicDetail`
- 覆盖接口：所有返回音乐对象的接口（搜索、按分类、按歌手、播放记录、点赞、收藏夹音乐、推荐音乐、多条件查询、智能搜索）以及 agent 的 `<music>` 标签（`localPlayUrl` / `localPreviewUrl` 同样按会员状态下发，并带 `needVip` / `duration` / `isPreview`）。
- 列表里没有 `need_vip=1` 的歌曲时不会查会员表（零额外查询）。
- 返回里字段：`needVip`、`duration`、`localPreviewUrl`、`isPreview`；`getMusicDetail` 另外返回 `isVip`（是否有效会员）与 `isPurchased`（是否已购该单曲），前端用 `isVip || isPurchased` 判断能否播完整版（2026-01 新增，见下文「25. 歌曲详情」）。
- `duration` 由 `test/update_music_duration.py` 批量从本地音频文件（ffprobe）回填（FastAPI 项目 `test/` 目录，手动执行）。

**会员相关表**（`vip_package` / `vip_order` / `user_vip`）与会员套餐/下单/支付接口（`getVipPackageList` / `getUserVipInfo` / `createVipOrder` / `payVipOrder`）都在 **pay 模块**，见 [pay.md](./pay.md)；本模块只读 `user_vip` 判断能否下发完整播放地址。
**单曲购买**的表（`music_order` / `user_music_purchase`）与接口（`getMusicSaleInfo` / `createMusicOrder` / `payMusicOrder` / `cancelMusicOrder` / `getMusicOrderList` / `getMusicPurchaseList` / `isMusicPurchased`）也都在 **pay 模块**，见 [pay.md](./pay.md)；售价在 `music.price` 列（0=不单卖）；本模块只读 `user_music_purchase` 判断已购单曲能否下发完整播放地址。
`music_vip_song` 表与 `music.permission` 字段已删除（改用 `music` 表上的 `need_vip` / `local_preview_url`）。


### 25. 歌曲详情（播放页用）

`GET /service/music/getMusicDetail?musicId=2`

> 分类列表（`getMusicListByCategoryId`）与搜索（`searchMusic` 普通/智能）**不返回**播放地址，播放地址统一由本接口下发；
> 接口**不返回 `playUrl`**（第三方远程地址，可能失效）。所有返回音乐对象的接口都带 `duration`（秒）。

**返回规则（按会员身份）**

| 歌曲 | 用户 | localPlayUrl | localPreviewUrl | isPreview |
|------|------|--------------|-----------------|-----------|
| need_vip=0（免费） | 任意 | 完整地址 | 试听地址（可空） | 不返回 |
| need_vip=1（会员） | 有效会员（`user_vip`：`is_forever=1` 或 `expire_time > now()`） | 完整地址 | 试听地址（可空） | 不返回 |
| need_vip=1（会员） | 非会员但已购买该单曲（`user_music_purchase`，永久有效） | 完整地址 | 试听地址（可空） | 不返回 |
| need_vip=1（会员） | 非会员 / 未登录且未购买 | **null** | 试听地址（可能为 null） | true |

前端逻辑：`localPlayUrl` 为空 → 用 `localPreviewUrl` 播放试听，并弹购买提示（`needVip=1 && !localPlayUrl`）：
可开通会员，或用 `getMusicSaleInfo` 查价后单曲购买（`createMusicOrder` → `payMusicOrder`，永久有效，见 [pay.md](./pay.md)）。
若两个都为 null（会员歌且还没生成试听文件）→ 提示需要会员并禁用播放。

**会员 / 已购标识（2026-01 新增，仅本接口返回）**

| 字段 | 类型 | 说明 |
|------|------|------|
| isVip | bool | 当前用户是否**有效会员**（读 `user_vip`：`is_forever=1` 或 `expire_time > now()`）；未登录为 false |
| isPurchased | bool | 当前用户是否**已购买这首单曲**（读 `user_music_purchase`，永久有效）；未登录为 false |

- 两个标识**按当前用户真实状态返回**（免费歌、未登录也会返回，不会因为歌免费就伪造会员/已购）。
- **会员 与 已购单曲 是重叠的两种权限**：`need_vip=1` 的会员歌，满足「有效会员 **或** 已购该单曲」任一条件就下发完整 `localPlayUrl`；都不满足时 `localPlayUrl=null`、`isPreview=true`，前端用 `localPreviewUrl` 播试听。
- 前端判断「能否播完整版」：`isVip || isPurchased`（等价于 `localPlayUrl` 是否为空）；会员到期后已购的单曲仍然永久可播。
- 单曲是否已购也可以单独调 pay 模块的 `isMusicPurchased` 查询（见 [pay.md](./pay.md)）。

歌曲不存在时返回 `status=FAIL, msg="歌曲不存在"`。

**price（单曲价格，2026-01 新增返回）**：本接口返回 `price`（来自 `music.price`，单位元，**两位小数的字符串**，如 `"0.00"` / `"3.50"`）。
- 数据库是 `DECIMAL(10,2)`，但 JSON 数字无法保留末尾的 0（`3.00` 前端会被当成整型 `3`），所以接口用**字符串**返回，保证带小数点；
- 前端展示直接显示即可；需要参与计算时用 `Number(price)` 转换；
- `"0.00"` = 不单卖；只有 `needVip=1 且 price>0` 的歌曲可以单曲购买（`getMusicSaleInfo` / `createMusicOrder` / `payMusicOrder` 见 [pay.md](./pay.md)）。
- 其他返回音乐对象的接口（列表 / 搜索 / 收藏等）的 `price` 同样是两位小数字符串。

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
    "price": "0.00",
    "duration": 262,
    "isPreview": null,
    "isLike": 0,
    "isVip": false,
    "isPurchased": true
  },
  "status": "SUCCESS",
  "msg": null,
  "total": null,
  "token": null
}
```


> 会员相关接口（`getUserVipInfo` / `getVipPackageList` / `createVipOrder` / `payVipOrder`）已迁到 **pay 模块**，接口路径前缀 `/service/pay/...`，详见 [pay.md](./pay.md)。

### 26. 按歌手ID查询歌手信息
- 接口：`GET /service/music/getMusicAuthorByAuthorId`
- 入参：`X-User-Id`（Header）+ Query：`authorId`（第三方歌手ID，对应 `music_authors.author_id`，数字）
- 出参：ResultEntity，data 为单条歌手信息（查不到返回 `FAIL`，`msg="歌手不存在"`；`authorId` 非数字返回 `FAIL`，`msg="歌手ID格式不正确"`）
- 字段：`id`、`authorId`、`authorName`、`categoryId`、`isPublish`、`avatar`、`type`、`country`、`birthday`、`identity`、`rank`、`createTime`、`updateTime`、`total`（该歌手的歌曲数量）、`isLike`（当前用户是否已收藏该歌手）
- SQL 与 Spring 项目 `MusicMapper.xml#getMusicAuthorByAuthorId` 一致：
  - 只按 `music_authors.author_id` 过滤，不按 `is_publish` 过滤；
  - 歌曲数量 `LEFT JOIN music ON t1.author_id = t2.author_id` 统计 `COUNT(t2.author_id)`（不按 `music.is_publish` 过滤）；
  - 收藏状态 `LEFT JOIN music_author_like ON t3.author_id = t1.author_id AND t3.user_id = :user_id`（关联键是 `author_id`，不是歌手主键 `id`）；
  - 极少数 `author_id` 在 `music_authors` 有 2 条重复记录（如周杰伦 `3520`），按 `rank` 降序、`id` 升序取第一条。
- 出参示例：
```json
{
  "data": {"id":1,"authorId":6051570,"authorName":"周杰伦","categoryId":1,"isPublish":1,"avatar":"https://example.com/avatar.jpg","type":1,"country":"中国","birthday":"1979-01-18","identity":1,"rank":1,"createTime":"2023-01-01T00:00:00","updateTime":"2023-01-01T00:00:00","total":8,"isLike":0},
  "status": "SUCCESS",
  "msg": null,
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

## 数据访问层（music/repositories）

原 `music_repository.py`（1872 行 / 42 个方法）按业务域拆成 7 个 Repository + 1 个字段转换模块，每个文件 130~450 行：

| 文件 | 类 | 职责 / 方法 |
|------|----|-------------|
| `music_repository.py` | `MusicRepository` | 基础曲库：`getKeywordMusic`、`getMusicCategoryList`、`getMusicListByCategoryId`、`getAuthorListByCategoryId`、`getMusicListByAuthorId`、`getRecommendMusic`、`getMusicDetail`、`checkMusicExists`、`getAuthorCategoryList` |
| `music_favorite_directory_repository.py` | `MusicFavoriteDirectoryRepository` | 收藏夹 + 收藏夹里的歌：`getFavoriteDirectoryList`、`createFavoriteDirectory`、`deleteFavoriteDirectory`、`updateFavoriteDirectory`、`getMusicListByFavoriteId`、`isMusicFavorite`、`insertMusicFavorite` |
| `music_like_repository.py` | `MusicLikeRepository` | 点赞（收藏的音乐）：`insertMusicLike`、`deleteMusicLike`、`checkMusicLikeExists`、`getMusicLikeList` |
| `music_record_repository.py` | `MusicRecordRepository` | 播放记录：`insertMusicRecord`、`getMusicRecordWithTimes`、`getMusicRecordForUpdate`、`getMusicTotalDuration`、`updateMusicRecordPlayDuration` |
| `music_play_stat_repository.py` | `MusicPlayStatRepository` | 播放统计 4 张表的 UPSERT 自增（`increment*` 共 8 个：播放次数 + 播放时长） |
| `music_author_favorite_repository.py` | `MusicAuthorFavoriteRepository` | 收藏歌手：`getFavoriteAuthorsByUserId`、`insertFavoriteAuthor`、`deleteFavoriteAuthor`、`checkAuthorExists`、`checkFavoriteExists` |
| `music_search_repository.py` | `MusicSearchRepository` | 搜索：`searchMusicByKeyword`（normal）、`searchMusicByCondition`（smart，走 `music_sql_builder`）、`queryMusicByConditions`（多条件） |
| `music_search_sql_repository.py` | `MusicSearchSqlRepository` | 智能搜索 SQL 缓存（`music_search_sql` 表，按 `(keyword, user_id)` 唯一） |
| `music_mapper.py` | — | `music_to_dict()`：music 行 → 字典（下划线字段名，由 `ResultUtil` 统一转驼峰；不下发 `play_url`） |

**SQL 写法约定**（与 Spring 对照一致）：
- **多表查询用原生 SQL**（`db.execute(text(...))`）：涉及 JOIN / 子查询 / 聚合的列表与统计 —— 分类/歌手/推荐/收藏夹列表、按歌手取歌、点赞列表、播放记录、搜索（关键词/条件/多条件）、收藏夹歌曲、收藏歌手、4 张统计表 UPSERT。这些 SQL 与 Spring MyBatis 的 SQL 尽量逐字对照。
- **简单单表查询用 ORM**（`db.query(...)`）：收藏夹增删改、点赞增删、收藏夹加歌、收藏歌手增删、歌曲详情（单表各查一次）、存在性校验、`music_record` 插入、分类/歌手分类列表等。
- 一个方法里只要主查询是多表，count/存在性校验也写在同一条原生 SQL 里（不混用 ORM），保持方法内写法一致。
- `music_like` 历史上出现过同一 `(music_id, user_id)` 重复行，原生 SQL 里统一用 `LEFT JOIN (SELECT DISTINCT music_id FROM music_like WHERE user_id = :user_id)` 子查询，避免结果扇出重复歌曲。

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
| price | decimal(10,2) | 否 | 0.00 | 单曲价格（元，2026-12 新增）；0=不单卖，`need_vip=1 且 price>0` 才允许单曲购买 |
| duration | int | 否 |  | 歌曲总时长（秒） |
| source_name | varchar(255) | 是 |  | 播放源 |
| source_url | varchar(1000) | 是 |  | 播放地址 |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |
| label | varchar(255) | 是 |  | 标签 |
| lyrics | text | 是 |  | 歌词 |

### 2. music_like

> 唯一约束：`uk_music_user(music_id, user_id)`（同一用户对同一首歌只能有一条点赞记录）。历史上 `music_like` 出现过重复行，列表 SQL 直接 `LEFT JOIN music_like` 会把同一首歌扇出成多行（第 1、2 条完全一样、一页返回 21 条）。已删除重复行 + 加唯一索引，列表 SQL 也改成 `SELECT DISTINCT music_id` 子查询兜底。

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
| category_id | int | 是 |  | 播放时所在类别id（前端 `insertMusicRecord` 传了就写，不传存 NULL；历史数据全为 NULL） |
| play_duration | int unsigned | 否 |  | 本次播放时长（秒；`updateMusicRecordPlayDuration` 上报，未上报为 0） |
| user_id | varchar(64) | 是 |  | 用户id |
| platform | varchar(255) | 是 |  | 平台 |
| device | varchar(255) | 是 |  | 设备型号 |
| create_time | datetime | 是 |  | 创建时间 |
| update_time | datetime | 是 |  | 更新时间 |
| version | varchar(255) | 是 |  | app版本 |

> 索引：`idx_user_music_time(user_id, music_id, create_time)`、`idx_music_time(music_id, create_time)`、`idx_create_time(create_time)`；`create_time` 默认 `CURRENT_TIMESTAMP`，插入时显式写入（避免历史数据 NULL 影响时间统计）。
> `category_id`：仅记录「这次播放来自哪个分类列表」，没有分类概念的入口（搜索/收藏夹/歌手页/推荐音乐）为 NULL；类别维度统计见下方 `music_category_play_stat` / `music_user_category_play_stat`（异步双写，同样只有传了 `categoryId` 才写）。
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

- 播放记录接口 `insertMusicRecord`：**同步**插入 `music_record`（唯一事实来源），**异步**更新统计表（用户×歌 / 歌 / 类别×歌 / 用户×类别，后两张只有传了 `categoryId` 才写）；
  统计失败只记 warning，**不回滚播放记录**，也不影响接口返回
- 同一首歌重复播放上报几次就计几次（不做去重）
- 播放时长：`insertMusicRecord` 时 `play_count +1`（`total_play_duration` 不变），`updateMusicRecordPlayDuration` 时只把差值累加到 `total_play_duration`（`play_count` 不变）；平均播放时长 ≈ `total_play_duration / play_count`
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
| total_play_duration | bigint unsigned | 否 |  | 累计播放时长（秒；上报播放时长时按差值累加） |
| first_play_time | datetime | 是 |  | 首次播放时间 |
| last_play_time | datetime | 是 |  | 最近播放时间（索引 idx_user_last） |
| create_time | datetime | 否 |  | 创建时间 |
| update_time | datetime | 否 |  | 更新时间（每次统计更新刷新） |

### 12. music_play_stat（歌曲播放记录统计表）

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| music_id | int | 否 | 主键 | 音乐id |
| play_count | bigint unsigned | 否 | 索引 | 该歌曲的播放总次数（idx_play_count，用于排名） |
| total_play_duration | bigint unsigned | 否 |  | 累计播放时长（秒；上报播放时长时按差值累加） |
| first_play_time | datetime | 是 |  | 首次播放时间 |
| last_play_time | datetime | 是 |  | 最近播放时间 |
| create_time | datetime | 否 |  | 创建时间 |
| update_time | datetime | 否 |  | 更新时间（每次统计更新刷新） |

### 13. music_category_play_stat（歌曲类别播放统计表）

> 播放记录异步写入：只有 `insertMusicRecord` 带 `categoryId` 才写；按「播放当时所在类别」计数（同一首歌从不同榜单播放，分别计入各自类别）。

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| category_id | int | 否 | 主键 | 音乐分类id（前端播放时上报的类别） |
| play_count | bigint unsigned | 否 | 索引 idx_play_count | 该类别播放总次数 |
| total_play_duration | bigint unsigned | 否 |  | 累计播放时长（秒；上报播放时长时按差值累加） |
| first_play_time | datetime | 是 |  | 首次播放时间 |
| last_play_time | datetime | 是 |  | 最近播放时间 |
| create_time | datetime | 否 |  | 创建时间 |
| update_time | datetime | 否 |  | 更新时间（每次统计更新刷新） |

### 14. music_user_category_play_stat（用户类别播放统计表）

| 字段 | 类型 | 空 | 键 | 说明 |
|------|------|-----|------|------|
| user_id | varchar(64) | 否 | 主键 | 用户id |
| category_id | int | 否 | 主键 | 音乐分类id |
| play_count | int unsigned | 否 |  | 该用户在该类别的播放总次数 |
| total_play_duration | bigint unsigned | 否 |  | 累计播放时长（秒；上报播放时长时按差值累加） |
| first_play_time | datetime | 是 |  | 首次播放时间 |
| last_play_time | datetime | 是 |  | 最近播放时间（索引 idx_user_last） |
| create_time | datetime | 否 |  | 创建时间 |
| update_time | datetime | 否 |  | 更新时间（每次统计更新刷新） |
