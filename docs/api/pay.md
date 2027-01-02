# pay 模块接口文档（会员服务）

> **模块名**：`pay`　**服务名**：`pay-service`
> **端口**：FastAPI `4012` / Spring Boot `3012`　**网关前缀**：`/service/pay/**`
> **职责**：会员套餐、用户会员情况、下单、支付（mock）、开通/续费；**单曲购买**（下单/支付/取消/订单列表/已购列表/是否已购/售卖信息）。
> 会员是**音乐、电影等业务共用**的（之前放在 music 模块，2026-12 抽成独立模块 `pay`）；单曲购买（2026-12 新增）接口和表也都在 pay 模块。

**表**（五张）：
| 表 | 说明 |
|----|------|
| `vip_package` | 会员套餐（月度/季度/年度…），含价格、天数、权益、排序、上架状态 |
| `vip_order` | 会员订单（订单号唯一，含套餐名/价格/天数的下单快照、支付状态、本单 vip 起止时间） |
| `user_vip` | 用户会员（一人一条，`is_forever=1` 或 `expire_time > now()` 才算有效会员） |
| `music_order` | 单曲订单（订单号唯一，含歌曲名/歌手/封面/价格快照、支付状态；一个用户同一首歌只允许一笔待支付订单） |
| `user_music_purchase` | 用户已购单曲（权益表，`uk(user_id, music_id)` 一人一歌一条，**永久有效**） |

> 表名历史：`music_vip_package` → `vip_package`、`music_vip_order` → `vip_order`、`music_user_vip` → `user_vip`（2026-12 重命名）。
> 音乐模块的 `getMusicDetail` 仍会读 `user_vip` 判断会员身份，并读 `user_music_purchase` 判断是否已购该单曲（播放地址下发规则见 `docs/api/music.md`）。
> 单曲售价在 `music.price` 列（元；0=不单卖），只有 `need_vip=1 且 price>0` 的歌才允许单曲购买。

## 接口总览

| 方法 | 路径 | 说明 | 鉴权 |
|------|------|------|------|
| GET | /service/pay/getUserVipInfo | 查询当前用户最近一次会员情况（套餐/到期时间/是否会员/是否过期） | 需 |
| GET | /service/pay/getVipPackageList | 查询会员套餐列表（上架的，按 sort 升序） | 否 |
| POST | /service/pay/createVipOrder | 创建会员订单（待支付，返回 orderNo） | 需 |
| POST | /service/pay/payVipOrder | 支付会员订单（mock 支付）并开通/续费会员 | 需 |
| GET | /service/pay/getPendingVipOrder | 查询当前用户的待支付会员订单（vip_order.pay_status=0） | 需 |
| POST | /service/pay/cancelVipOrder | 取消待支付的会员订单（待支付 -> 已取消） | 需 |
| GET | /service/pay/getMusicSaleInfo | 查询单曲售卖信息（歌名/歌手/价格/能否购买） | 否 |
| POST | /service/pay/createMusicOrder | 创建单曲订单（待支付，返回 orderNo） | 需 |
| POST | /service/pay/payMusicOrder | 支付单曲订单（mock 支付）并写入已购权益（永久有效） | 需 |
| POST | /service/pay/cancelMusicOrder | 取消待支付的单曲订单 | 需 |
| GET | /service/pay/getMusicOrderList | 我的单曲订单列表（可按 payStatus 过滤，分页） | 需 |
| GET | /service/pay/getMusicPurchaseList | 我已购的单曲列表（分页） | 需 |
| GET | /service/pay/isMusicPurchased | 单曲是否已购买（详情页/播放页判断） | 需 |
| GET | /service/pay/getPendingMusicOrder | 查询当前用户某首歌的待支付单曲订单（下单前判断；有待支付订单时不能新建订单） | 需 |

> 前端常见组合：进会员页 → `getVipPackageList` 拉套餐 + `getUserVipInfo` 拉当前会员状态；
> 点击购买 → `createVipOrder` 拿 `orderNo` → `payVipOrder` 支付并开通/续费 → 再调 `getUserVipInfo` 刷新。
>
> 单曲购买：播放页发现会员歌不能播（`localPlayUrl=null`、`isPreview=true`）→ `getMusicSaleInfo` 看价格 → `createMusicOrder` 拿 `orderNo` → `payMusicOrder` 支付 → `isMusicPurchased`/`getMusicPurchaseList` 刷新，再次 `getMusicDetail` 就能拿到完整播放地址。

## 通用规则

- **会员判定**：`user_vip.is_forever = 1` 或 `expire_time > now()` 即有效会员；没记录 / 已过期都按非会员处理。
- **续费叠加**：`base = max(now(), 当前 expire_time)`，`new_expire = base + 套餐 duration_days`
  - 未过期：在原到期时间上继续加（剩 10 天 + 月度 30 天 = 剩 40 天）
  - 已过期 / 首次购买：从当前时间算起
  - 永久会员（`is_forever=1`）或永久套餐（`packageType=forever`）：保持永久，不叠加
  - `startTime` 只在首次开通时写入，续费保持不变
- **幂等**：`payVipOrder` 重复调用不会重复叠加天数（订单 `pay_status` 从 0 变 1 时用条件更新 + 行锁兜住），已支付时返回当前状态并 `msg="订单已支付，无需重复支付"`。
- **不支持退款**：本项目不做退款功能（`payStatus` 只会是 0/1/2，不会出现 3）。
- **只能支付自己的订单**：别人的订单返回 `status=FAIL, msg="订单不存在"`。
- **取消待支付订单**：`cancelVipOrder` 只能取消自己的待支付订单（`payStatus` 0→2），已支付不能取消，已取消幂等；取消后 `user_vip` 不变，订单不能再支付（`payVipOrder` → 「订单状态不可支付」）；待支付订单查询用 `getPendingVipOrder`。

**单曲购买规则**（与会员互不影响）：
- **能买什么**：只有 `music.need_vip = 1` 且 `music.price > 0` 的歌可以单曲购买；免费歌提示「该歌曲为免费歌曲，无需购买」；`need_vip=1` 但没设价提示「该歌曲暂不支持单曲购买」。
- **有效会员不能买**：有效会员下单直接拦截，`msg="您已是会员，可直接播放完整版，无需购买"`（会员本来就免费用）。
- **已购不能再买**：`user_music_purchase` 有记录时拦截，`msg="您已购买过该单曲，无需重复购买"`。
- **同一首歌只能有一笔待支付订单**：再下单拦截，`msg="您有未支付订单（订单号），请先支付或取消后再下单"`（此时 `data` 里带这笔待支付订单，字段同 `getPendingMusicOrder`）；下单前可先调 `getPendingMusicOrder` 查有没有待支付订单。
- **购买永久有效**：`payMusicOrder` 支付成功后写 `user_music_purchase`（唯一键 `(user_id, music_id)` + `INSERT IGNORE` 幂等），之后不受会员到期影响，`getMusicDetail` 一直下发完整 `localPlayUrl`。
- **幂等/取消**：订单已支付重复支付返回 `msg="订单已支付，无需重复支付"`；`cancelMusicOrder` 只能取消待支付（`payStatus` 0→2），已支付不能取消，已取消幂等返回；已取消/不存在订单不能支付。
- **价格/歌名/歌手/封面全部来自 DB（music 表）**，下单时做快照，菜单改价不影响历史订单；不支持退款。

## 接口详情

### 1. 查询当前用户会员情况

`GET /service/pay/getUserVipInfo`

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
| packageId | int? | 最近一次购买的套餐 ID（`vip_package.id`） |
| packageName | string? | 最近一次购买的套餐名称（月度套餐 / 季度套餐 / 年度套餐…） |
| lastOrderNo | string? | 最近一次订单号（`vip_order.order_no`） |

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


### 2. 查询会员套餐列表

`GET /service/pay/getVipPackageList`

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


### 3. 创建会员订单（下单）

`POST /service/pay/createVipOrder?packageId=1`

- 只允许购买**上架**（`status=1`）的套餐；订单里存套餐名/价格/天数快照（套餐日后改价不影响历史订单）
- 本接口**只下单，不改变会员状态**；拿到 `orderNo` 后调用 `payVipOrder` 完成支付
- 订单状态：`payStatus` 0=待支付 1=已支付 2=已取消 3=已退款（**不支持退款**，不会出现 3）

**返回字段**：`orderNo`、`payStatus`(0)、`payType`(null)、`payTime`(null)、`price`、`packageId`、`packageName`、`durationDays`、
`vipStartTime`(null)、`vipExpireTime`(null)，以及与当前会员状态相关的 `isVip`／`isExpired`／`isForever`／`vipLevel`／`startTime`／`expireTime`／`lastOrderNo`。

### 4. 支付会员订单（mock 支付）并开通/续费

`POST /service/pay/payVipOrder?orderNo=VIP202612162143475969`

- mock 支付：调用即成功（`payType=mock`、`payTime=now`、`transactionId=MOCK...`），同一事务里把订单改成已支付并更新 `user_vip`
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
## 单曲购买接口详情（2026-12 新增）

> 全部在 pay 模块（`/service/pay/*`），FastAPI 与 Spring Boot 两端字段一致。订单表 `music_order`、权益表 `user_music_purchase`、售价在 `music.price`。
> 单曲购买**永久有效**：支付成功后不论会员是否到期，`getMusicDetail` 都下发完整 `localPlayUrl`（见 `docs/api/music.md` 的掩码规则）。

### 5. 查询单曲售卖信息

`GET /service/pay/getMusicSaleInfo?musicId={id}`（不依赖用户身份，无需 token 也可查）

| 字段 | 类型 | 说明 |
|------|------|------|
| musicId | int | 歌曲ID |
| songName | string | 歌曲名 |
| authorName | string? | 歌手名 |
| cover | string? | 封面 |
| needVip | int | 是否会员专享：1=是 0=免费 |
| price | number | 单曲价格（元，来自 `music.price`） |
| canBuy | bool | 能否单曲购买：`needVip=1 且 price>0` |

```json
{"data":{"musicId":19,"songName":"曾经心痛","authorName":"周杰伦","cover":"/static/music/cover.jpg","needVip":1,"price":3.00,"canBuy":true},"status":"SUCCESS"}
```

### 6. 创建单曲订单（待支付）

`POST /service/pay/createMusicOrder?musicId={id}`（Header：`X-User-Id`）

校验顺序与失败文案（`status=FAIL`）：

| 情况 | msg |
|------|-----|
| 歌曲不存在 | `歌曲不存在` |
| 免费歌（needVip=0） | `该歌曲为免费歌曲，无需购买` |
| 会员专享但未设价（price<=0） | `该歌曲暂不支持单曲购买` |
| 有效会员下单 | `您已是会员，可直接播放完整版，无需购买` |
| 已购买过 | `您已购买过该单曲，无需重复购买` |
| 同一首歌有未支付订单 | `您有未支付订单（{orderNo}），请先支付或取消后再下单` |

成功返回（订单快照 + `isPurchased=false`）：

```json
{"data":{"orderNo":"MO202612312359590001","payStatus":0,"payType":null,"payTime":null,"price":3.00,
 "musicId":19,"songName":"曾经心痛","authorName":"周杰伦","cover":"/static/music/cover.jpg",
 "createTime":"2026-12-31T23:59:59","isPurchased":false},"status":"SUCCESS"}
```

### 7. 支付单曲订单（mock 支付）并写入已购权益

`POST /service/pay/payMusicOrder?orderNo={orderNo}`（Header：`X-User-Id`）

- 订单已支付 → 幂等：`status=SUCCESS`，`msg="订单已支付，无需重复支付"`（不会重复写权益）
- 订单已取消 / 状态不可支付 → `FAIL msg="订单状态不可支付"`；订单不存在或不是自己的 → `FAIL msg="订单不存在"`
- 事务：`SELECT ... FOR UPDATE` 锁订单行 → 待支付改已支付（条件更新 `pay_status=0`，受影响行数=1 才继续）→ `INSERT IGNORE` 写 `user_music_purchase` → 提交
- 成功：`status=SUCCESS`，`msg="支付成功，单曲已购买（永久有效）"`，data 与下单同结构，`payStatus=1`、`payType="mock"`、`payTime`、`isPurchased=true`
- 不支持退款

### 8. 取消待支付的单曲订单

`POST /service/pay/cancelMusicOrder?orderNo={orderNo}`（Header：`X-User-Id`）

- 待支付 → `payStatus` 0→2，`status=SUCCESS`，`msg="订单已取消"`
- 已取消 → 幂等 `status=SUCCESS`，`msg="订单已取消"`；已支付 → `FAIL msg="订单已支付，无法取消"`；不存在 → `FAIL msg="订单不存在"`

### 9. 我的单曲订单列表

`GET /service/pay/getMusicOrderList?pageNum=1&pageSize=20&payStatus={0|1|2}`（`payStatus` 可不传=查全部）

- 按下单时间倒序分页，`total` 为订单总数；`data` 每项为订单快照 + `isPurchased`（该歌是否已拥有）

### 10. 我已购的单曲列表

`GET /service/pay/getMusicPurchaseList?pageNum=1&pageSize=20`

- 按购买时间倒序分页，`total` 为已购条数；`data` 每项：

| 字段 | 说明 |
|------|------|
| musicId | 歌曲ID |
| songName / authorName / cover | 歌曲信息（取 music 表最新值；歌曲已删用订单快照兜底） |
| price | 成交价快照（元） |
| orderNo | 关联订单号 |
| payTime | 购买时间 |

### 11. 单曲是否已购买

`GET /service/pay/isMusicPurchased?musicId={id}`（Header：`X-User-Id`）

```json
{"data":{"musicId":19,"isPurchased":true,"orderNo":"MO202612312359590001","payTime":"2026-12-31T23:59:59"},"status":"SUCCESS"}
```

### 12. 查询待支付的单曲订单

`GET /service/pay/getPendingMusicOrder?musicId={id}`（Header：`X-User-Id`）

- 按 `userId`（Header）+ `musicId` 查当前用户这首歌的**待支付**订单（`music_order.pay_status=0`）
- 同一用户同一首歌只允许有一笔待支付订单；**查到待支付订单时 `createMusicOrder` 会被拦截**
  （`status=FAIL`，`msg="您有未支付订单（订单号），请先支付或取消后再下单"`，且 `data` 里带这笔待支付订单）
- 返回字段（没有待支付订单时 `hasPendingOrder=false`，其余订单字段为 `null`）：

| 字段 | 类型 | 说明 |
|------|------|------|
| hasPendingOrder | bool | 是否有待支付订单 |
| orderNo | string? | 待支付订单号（去找 `payMusicOrder` / `cancelMusicOrder`） |
| payStatus | int? | 固定 0（待支付） |
| payType / payTime | string? | 待支付时都为 null |
| price | number? | 订单金额快照（元） |
| musicId | int | 歌曲ID |
| songName / authorName / cover | string? | 下单时的歌曲快照 |
| createTime | string? | 下单时间 |
| isPurchased | bool | 是否已拥有该单曲（待支付时为 false；已购请求会返回 false 且 hasPendingOrder=false） |

```json
{"data":{"hasPendingOrder":true,"orderNo":"MO202612312359590001","payStatus":0,"payType":null,"payTime":null,
 "price":3.00,"musicId":19,"songName":"曾经心痛","authorName":"周杰伦","cover":"/static/music/cover.jpg",
 "createTime":"2026-12-31T23:59:59","isPurchased":false},"status":"SUCCESS"}
```

没有待支付订单：

```json
{"data":{"hasPendingOrder":false,"orderNo":null,"payStatus":null,"payType":null,"payTime":null,"price":null,
 "musicId":19,"songName":null,"authorName":null,"cover":null,"createTime":null,"isPurchased":false},"status":"SUCCESS"}
```

> 前端流程：点「购买单曲」→ 先调 `getPendingMusicOrder`：
> `hasPendingOrder=true` → 直接用返回的 `orderNo` 调 `payMusicOrder` 继续支付，或 `cancelMusicOrder` 取消；
> `hasPendingOrder=false` → 调 `createMusicOrder` 下单。

## 会员订单待支付查询 / 取消（2026-01 新增）

> 与单曲购买的同名能力对应（`getPendingMusicOrder` / `cancelMusicOrder`）；都读取 / 更新 `vip_order` 表。

### 13. 查询待支付的会员订单

`GET /service/pay/getPendingVipOrder`（Header：`X-User-Id`）

- 查当前用户 `vip_order` 里 `pay_status=0` 的订单（最新一笔），用于会员页提示「您有待支付的订单」/ 下单前判断
- 返回字段（没有待支付订单时 `hasPendingOrder=false`，其余订单字段为 `null`）：

| 字段 | 类型 | 说明 |
|------|------|------|
| hasPendingOrder | bool | 是否有待支付的会员订单 |
| orderNo | string? | 待支付订单号（拿去调 `payVipOrder` / `cancelVipOrder`） |
| payStatus | int? | 固定 0（待支付） |
| payType / payTime | string? | 待支付时都为 null |
| price | number? | 订单金额快照（元） |
| packageId / packageName / durationDays | — | 套餐快照 |
| vipStartTime / vipExpireTime | string? | 待支付时为 null（支付后才回填） |
| createTime | string? | 下单时间 |

```json
{"data":{"hasPendingOrder":true,"orderNo":"VIP202612312359590001","payStatus":0,"payType":null,"payTime":null,
 "price":15.00,"packageId":1,"packageName":"月度套餐","durationDays":30,
 "vipStartTime":null,"vipExpireTime":null,"createTime":"2026-12-31T23:59:59"},"status":"SUCCESS"}
```

没有待支付订单：

```json
{"data":{"hasPendingOrder":false,"orderNo":null,"payStatus":null,"payType":null,"payTime":null,"price":null,
 "packageId":null,"packageName":null,"durationDays":null,"vipStartTime":null,"vipExpireTime":null,
 "createTime":null},"status":"SUCCESS"}
```

### 14. 取消待支付的会员订单

`POST /service/pay/cancelVipOrder?orderNo={orderNo}`（Header：`X-User-Id`）

- 待支付（`payStatus=0`）→ `pay_status` 0→2，`status=SUCCESS`，`msg="订单已取消"`（`data` 为订单快照，`payStatus=2`）
- 已取消（`payStatus=2`）→ 幂等返回 `SUCCESS`，`msg="订单已取消"`
- 已支付（`payStatus=1`）→ `FAIL msg="订单已支付，无法取消"`；不存在 / 别人的订单 → `FAIL msg="订单不存在"`
- 已取消的订单不能再支付（`payVipOrder` 返回 `FAIL msg="订单状态不可支付"`）
- 取消不涉及退款（订单本来就没支付）；本项目不支持退款
- 取消不会改动 `user_vip`（会员到期时间不变）

## 请求体实体字段

**InsertMusicRecordSchema**

| 字段 | 类型 | 说明 |
|------|------|------|
| musicId | int | 音乐 id |
| platform | str | 平台 |
| device | str | 设备 |
| version | str | app 版本 |

**FavoriteDirectoryCreateSchema**：`name`（收藏夹名称）

**FavoriteDirectoryUpdateSchema**：`id`（收藏夹 ID）、`name`（新名称）

## 涉及的表结构

> 数据库：MySQL `127.0.0.1:3306/play`（root）。以下为本模块接口读写涉及的表结构。

## 涉及的表结构

### 1. vip_package（会员套餐）

| 字段 | 类型 | 说明 |
|------|------|------|
| id | int | 主键 |
| name | varchar(64) | 套餐名称 |
| package_type | varchar(16) | 套餐类型：duration=按时长 / forever=永久 |
| price | decimal(10,2) | 现价（元） |
| original_price | decimal(10,2)? | 原价（划线价） |
| duration_days | int | 有效天数 |
| description | varchar(255)? | 套餐说明 |
| benefit | varchar(500)? | 权益说明（JSON 数组字符串） |
| is_recommend | tinyint | 是否推荐：1=推荐 |
| sort | int | 排序，越小越靠前 |
| status | tinyint | 1=上架 0=下架 |
| create_time / update_time | datetime | 创建/更新时间 |

### 2. vip_order（会员订单）

| 字段 | 类型 | 说明 |
|------|------|------|
| id | int | 主键 |
| order_no | varchar(64) | 订单号（唯一，业务生成：VIP + 时间 + 随机数） |
| user_id | varchar(64) | 用户ID |
| package_id | int | 套餐ID |
| package_name | varchar(64) | 套餐名称快照 |
| price | decimal(10,2) | 支付金额快照 |
| duration_days | int | 本单增加的会员天数快照 |
| pay_status | tinyint | 0=待支付 1=已支付 2=已取消 3=已退款（无退款） |
| pay_type | varchar(16)? | alipay/wechat/mock |
| pay_time | datetime? | 支付时间 |
| transaction_id | varchar(64)? | 第三方交易号（mock 为 MOCK+时间） |
| vip_start_time | datetime? | 本单生效起点（`base`） |
| vip_expire_time | datetime? | 本单生效后的到期时间 |
| create_time / update_time | datetime | 创建/更新时间 |

### 3. user_vip（用户会员，一人一条）

| 字段 | 类型 | 说明 |
|------|------|------|
| id | int | 主键 |
| user_id | varchar(64) | 用户ID（唯一，对应 `user.id`） |
| vip_level | tinyint | 会员等级（预留，目前 1） |
| start_time | datetime | 本段会员起始时间（首次开通时间） |
| expire_time | datetime | 会员到期时间（永久会员为 9999-12-31 23:59:59） |
| is_forever | tinyint | 是否永久会员：1=是 0=否 |
| last_package_id | int? | 最近一次购买的套餐ID |
| last_order_no | varchar(64)? | 最近一次订单号 |
| create_time / update_time | datetime | 创建/更新时间 |

### 4. music_order（单曲订单，pay 模块）

| 字段 | 类型 | 说明 |
|------|------|------|
| id | int | 主键 |
| order_no | varchar(64) | 订单号（唯一，业务生成：MO + yyyyMMddHHmmss + 4 位随机） |
| user_id | varchar(64) | 用户ID |
| music_id | int | 歌曲ID（`music.id`） |
| song_name | varchar(255) | 歌曲名快照 |
| author_name | varchar(255)? | 歌手名快照 |
| cover | varchar(255)? | 封面快照 |
| price | decimal(10,2) | 支付金额快照（元，下单时取 `music.price`） |
| pay_status | tinyint | 0=待支付 1=已支付 2=已取消 3=已退款（无退款） |
| pay_type | varchar(16)? | alipay/wechat/mock |
| pay_time | datetime? | 支付时间 |
| transaction_id | varchar(64)? | 第三方交易号（mock 为 MOCK+时间） |
| create_time / update_time | datetime | 创建/更新时间 |

索引：`uk_music_order_no(order_no)`、`idx_music_order_user(user_id, pay_status, create_time)`、`idx_music_order_music(music_id)`。

### 5. user_music_purchase（用户已购单曲，权益表）

| 字段 | 类型 | 说明 |
|------|------|------|
| id | int | 主键 |
| user_id | varchar(64) | 用户ID |
| music_id | int | 歌曲ID（`music.id`） |
| order_no | varchar(64) | 关联订单号（`music_order.order_no`） |
| price | decimal(10,2) | 成交价快照（元） |
| create_time | datetime | 购买时间（永久有效） |

索引：`uk_user_music(user_id, music_id)`（一人一歌一条，重复支付 `INSERT IGNORE` 不会多写）、`idx_ump_music(music_id)`。

### 6. music.price（单曲售价，music 表新增列）

| 字段 | 类型 | 说明 |
|------|------|------|
| price | decimal(10,2) | 单曲价格（元）；默认 0.00 = 不单卖；`need_vip=1 且 price>0` 才允许单曲购买（运营在库里改价） |

