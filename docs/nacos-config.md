# Nacos 配置中心（Spring Boot 项目）

本文档说明本项目**如何从 Nacos 读取配置**，以及各服务对应的 dataId、加载优先级和常见问题。

> 现状：Spring Boot 项目已接入 Nacos 配置中心；FastAPI 项目目前**只使用 Nacos 做服务注册**（`common/utils/nacos_util.py`），配置仍来自 `.env`。

## 1. 环境信息

| 项 | 值 |
|---|---|
| Nacos 版本 | 3.0.2（standalone） |
| 服务端 API 端口 | **8848**（SDK / Spring Cloud 连这个） |
| 控制台端口 | **8849**（浏览器访问 `http://localhost:8849/nacos`） |
| gRPC 端口 | 9848 / 9849 |
| 鉴权 | 已开启，账号 `nacos / nacos` |
| namespace | `public` |
| group | `DEFAULT_GROUP` |

> 注意：`.env` 或启动参数里的 `NACOS_SERVER_ADDR` 必须是 **8848**；8849 只是控制台，SDK 连它会失败。

## 2. 加载方式（Spring Boot 3 / Spring Cloud 2022+）

本项目的各模块都通过 `spring.config.import` 从 Nacos 拉配置（这是 Boot3 时代的唯一生效方式；
`spring.cloud.nacos.config.shared-configs` 这类老写法在没有 `spring-cloud-starter-bootstrap` +
`bootstrap.yml` 的情况下**不生效**）。

每个模块的 `application.yml` 里都有：

```yaml
spring:
  config:
    import:
      - optional:nacos:common-config.yaml?group=DEFAULT_GROUP          # 公共配置
      - optional:nacos:${spring.application.name}.yaml?group=DEFAULT_GROUP  # 服务级配置
```

要点：

- `optional:` 前缀表示「Nacos 里没有这个 dataId、或者 Nacos 连不上时不报错，继续用本地默认值」，
  所以本地离线也能启动。
- dataId 是**精确匹配**的字符串：`common-config.yml` 和 `common-config.yaml` 是两个不同的 dataId，
  写错扩展名会静默拿不到配置。
- 导入的配置**优先级高于本地 `application.yml`**（Nacos 值 > 本地默认值），但低于命令行参数 /
  系统环境变量。

## 3. 各服务对应的 dataId

| 模块 | `spring.application.name` | 服务级 dataId | 端口 |
|---|---|---|---|
| gateway | gateway | `gateway.yaml` | 3009 |
| user | user-service | `user-service.yaml` | 3005 |
| movie | movie-service | `movie-service.yaml` | 3001 |
| music | music-service | `music-service.yaml` | 3002 |
| social | social-service | `social-service.yaml` | 3003 |
| circle | circle-service | `circle-service.yaml` | 3004 |
| chat | chat-service | `chat-service.yaml` | 3006 |
| tenant | tenant-service | `tenant-service.yaml` | 3007 |
| agent | agent-service | `agent-service.yaml` | 3010 |
| company | company-service | `company-service.yaml` | 3011 |
| pay | pay-service | `pay-service.yaml` | 3012 |

所有模块另外都会加载公共配置 `common-config.yaml`。

## 4. 两类配置怎么分

- **`common-config.yaml`（公共）**：多个服务共用的值，例如
  `MYSQL_PASSWORD`、`EMAIL`、`EMAIL_PASSWORD`、`SECRET` 等。
  各模块的 `application.yml` 里用 `${KEY:默认值}` 占位符引用，例如 `${MYSQL_PASSWORD}`。
- **`<app>.yaml`（服务级）**：只属于某个服务的覆盖项，例如 `server.port`、灰度开关、该服务独有的
  feature flag。示例：

```yaml
# music-service.yaml
server:
  port: 3002
```

> 目前各服务级 dataId 里的 `server.port` 与本地 `application.yml` 一致，仅用于演示「启动信息可放 Nacos 管理」。
> 后续想调端口/加开关，只改 Nacos 重启服务即可，不用改代码。

## 5. 生效与刷新

- **启动时读取**：服务启动即加载，本地调试可看日志确认：
  ```
  [Nacos Config] Listening config: dataId=music-service.yaml, group=DEFAULT_GROUP
  [Nacos Config] Listening config: dataId=common-config.yaml, group=DEFAULT_GROUP
  ```
- **热更新**：`NacosContextRefresher` 会监听变更，但**只有标了 `@RefreshScope` 的 Bean 才会真正刷新**；
  `server.port`、数据源连接池这类由容器在启动时固定的项，改完必须重启服务。

## 6. 常见问题

| 现象 | 原因 / 处理 |
|---|---|
| 日志里没有 `Listening config` | `spring.config.import` 没生效：检查是否有该配置块、dataId 扩展名是否写错（`.yml` vs `.yaml`） |
| 配置改了不生效 | 该配置项不在 `@RefreshScope` 内 → 重启服务；或改的不是对应 dataId |
| 启动报 `No spring.config.import property has been defined` | 引入了 `spring-cloud-starter-alibaba-nacos-config` 但没写 `spring.config.import`（本项目已写 `optional:`，不会触发） |
| 连不上 Nacos | `NACOS_SERVER_ADDR` 用了 8849（应为 8848）；或 Nacos 未启动（此时 `optional:` 会退回本地默认值） |
| 读到了旧的密钥 | Nacos 里的值优先级高于本地，检查 `common-config.yaml` 是否还是旧值 |

## 7. 本地验证命令

```bash
# 控制台登录拿 token（8849 = 控制台端口）
TOKEN=$(curl -s -X POST "http://127.0.0.1:8849/nacos/v3/auth/user/login" \
  -d "username=nacos&password=nacos" | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')

# 列出 public / DEFAULT_GROUP 下的所有配置
curl -s "http://127.0.0.1:8849/nacos/v3/console/cs/config/list?pageNo=1&pageSize=50&namespaceId=public&groupName=DEFAULT_GROUP&dataId=" \
  -H "accessToken: $TOKEN"

# 读某个 dataId 的内容
curl -s "http://127.0.0.1:8849/nacos/v3/console/cs/config?dataId=music-service.yaml&groupName=DEFAULT_GROUP&namespaceId=public" \
  -H "accessToken: $TOKEN"
```

## 8. 后续（方案 B，未实施）

若要把 FastAPI 项目也接到 Nacos，计划是：

1. Nacos 里新增 `play-config.yaml`（沿用现有 `KEY: value` 平铺风格，两端共用一份）；
2. FastAPI 在 `main.py` 最顶部加载（顺序：系统环境变量 > Nacos > `.env` 兜底，Nacos 不可用自动回退）；
3. 启动信息（服务名/模块/端口）单独放 `launcher.yaml`，供 `launcher.py` 与 `start_with_nacos.sh` 读取，
   消掉现在两处硬编码。

`NACOS_HOST/PORT/USERNAME/PASSWORD` 这类「连 Nacos 本身需要的信息」必须留在本地 `.env`，不能放进 Nacos。
