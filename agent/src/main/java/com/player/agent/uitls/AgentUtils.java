package com.player.agent.uitls;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.player.agent.config.MongoChatMemory;
import com.player.agent.constants.SystemtConstants;
import com.player.agent.entity.AgentParamsEntity;
import com.player.agent.mapper.AgentMapper;
import com.player.agent.client.PayFeignClient;
import com.player.agent.tool.AgentMusicTool;
import com.player.agent.tool.AgentPayTool;
import com.player.agent.tool.AgentToolContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
public class AgentUtils {

    private static AgentMapper agentMapper;
    private static MongoChatMemory mongoChatMemory;
    private static PayFeignClient payFeignClient;
    private static final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public void setAgentMapper(AgentMapper agentMapper) {
        AgentUtils.agentMapper = agentMapper;
    }

    @Autowired
    public void setMongoChatMemory(MongoChatMemory mongoChatMemory) {
        AgentUtils.mongoChatMemory = mongoChatMemory;
    }

    @Autowired
    public void setPayFeignClient(PayFeignClient payFeignClient) {
        AgentUtils.payFeignClient = payFeignClient;
    }

    public static Flux<String> processChat(
            AgentParamsEntity agentParamsEntity,
            ChatClient chatClient,
            String systemPromptContent
    ) {
        try {
            String prompt = agentParamsEntity.getPrompt();
            String userId = agentParamsEntity.getUserId();
            String chatId = agentParamsEntity.getChatId();
            log.info("开始处理聊天 - 用户: {}, 会话ID: {}, 查询内容: {}", userId, chatId, prompt);

            try {
                // 步骤1：先生成SQL并执行查询（同时判断 action：search=查询 / tool=收藏夹·音乐圈等操作 / none=与音乐无关）
                SQLResult sqlResult = generateAndExecuteSQL(agentParamsEntity, chatClient);
                log.info("SQL查询完成 - action: {}, 数据条数: {}, 错误: {}",
                        sqlResult.getAction(),
                        sqlResult.getData().size(),
                        sqlResult.getError());

                boolean isSearch = "search".equalsIgnoreCase(sqlResult.getAction())
                        && sqlResult.getSql() != null && !sqlResult.getSql().trim().isEmpty();

                // 步骤2：提取不到查询 SQL -> 调用工具（收藏夹 / 音乐圈等操作类请求）；
                //        没有匹配到对应工具 -> 统一回复「只能回答与音乐相关的问题」
                if (!isSearch) {
                    // 原生 tool calling 多步调用：执行过程中实时吐出「正在调用工具 / 工具结果」进度，
                    // 最后再吐最终回答（不会再等全部跑完才一次性返回）
                    return handleToolIntentStream(agentParamsEntity, chatClient);
                }

                // 步骤3：基于SQL结果生成最终回答
                Flux<String> answerFlux = generateFinalAnswer(agentParamsEntity, chatClient, systemPromptContent, sqlResult);

                // 步骤4：把 SQL 查询结果以 <music> 标签追加在回答末尾，供前端解析生成音乐列表
                //        （无数据时 buildMusicTag 返回空串 -> 不输出该标签）
                String musicTag = buildMusicTag(sqlResult.getData(), userId);
                return musicTag.isEmpty() ? answerFlux : answerFlux.concatWith(Flux.just(musicTag));
            } catch (Exception e) {
                log.error("处理聊天时发生错误", e);
                return Flux.just(formatErrorMessage(e, agentParamsEntity.getLanguage()));
            }
        } catch (Exception e) {
            log.error("处理聊天时发生未知错误", e);
            return Flux.error(e);
        }
    }

    /**
     * 生成SQL并执行查询
     */
    private static SQLResult generateAndExecuteSQL(AgentParamsEntity params, ChatClient chatClient) throws JsonProcessingException {
        String userMessage = String.format(
                "用户ID: %s\n" +
                        "查询类型: %s\n" +
                        "用户查询: %s\n\n" +
                        "请根据以下规则生成SQL：\n" +
                        "1. 查询类型为 '%s'，这是普通音乐查询，只需要查询music表\n" +
                        "2. music表没有user_id字段，不要添加user_id条件\n" +
                        "3. 使用模糊查询时用LIKE，精确查询时用=\n" +
                        "4. SQL中的中文字符请使用原始中文字符，不要使用Unicode转义！\n" +
                        "5. 如果查询的是一般音乐信息，不要关联用户表",
                params.getUserId() != null ? params.getUserId() : "未知用户",
                params.getType() != null ? params.getType() : "music",
                params.getPrompt(),
                params.getType() != null ? params.getType() : "music"
        );

        Message systemMessage = new SystemMessage(SystemtConstants.sqlGeneratorPrompt(
                params.getUserId() != null ? params.getUserId() : "未知用户"));
        Message userMessageObj = new UserMessage(userMessage);

        Prompt prompt = new Prompt(List.of(systemMessage, userMessageObj));

        log.info("发送SQL生成请求 - 查询类型: {}, 用户查询: {}", params.getType(), params.getPrompt());

        // 注意：ChatClient 默认挂了 MessageChatMemoryAdvisor，必须传会话ID（否则报 conversationId cannot be null）
        String sqlResponse = chatClient.prompt(prompt)
                .advisors(advisorSpec -> {
                    advisorSpec.param("CHAT_ID", params.getChatId());
                    advisorSpec.param("USER_ID", params.getUserId());
                    advisorSpec.param(ChatMemory.CONVERSATION_ID,
                            MongoChatMemory.conversationId(params.getUserId(), params.getChatId()));
                })
                .call()
                .content();
        log.info("收到SQL生成响应: {}", sqlResponse);

        // --- 新增：清理响应内容，移除可能存在的JSON代码块标记 ---
        String cleanedResponse = sqlResponse.trim();
        // 移除开头的 ```json 或 ``` 等标记
        if (cleanedResponse.startsWith("```")) {
            int firstNewline = cleanedResponse.indexOf("\n");
            if (firstNewline != -1) {
                cleanedResponse = cleanedResponse.substring(firstNewline + 1).trim();
            }
        }
        // 移除结尾的 ```
        if (cleanedResponse.endsWith("```")) {
            cleanedResponse = cleanedResponse.substring(0, cleanedResponse.length() - 3).trim();
        }
        log.info("清理后的响应内容: {}", cleanedResponse);
        // --- 清理逻辑结束 ---

        JsonNode jsonNode = objectMapper.readTree(cleanedResponse);
        String sql = jsonNode.has("sql") ? jsonNode.get("sql").asText() : "";
        String promptDescription = jsonNode.has("prompt") ? jsonNode.get("prompt").asText() : params.getPrompt();

        SQLResult result = new SQLResult();
        result.setOriginalPrompt(promptDescription);
        result.setSql(sql);
        result.setData(Collections.emptyList());

        // action: search=查询类（有 SQL）/ tool=操作类（交给工具）/ none=与音乐无关；缺省时按有无 SQL 推断
        String action = jsonNode.hasNonNull("action") ? jsonNode.get("action").asText() : "";
        if (action == null || action.trim().isEmpty()) {
            action = (sql != null && !sql.trim().isEmpty()) ? "search" : "none";
        }
        result.setAction(action.trim().toLowerCase());

        if (sql != null && !sql.trim().isEmpty()) {
            try {
                log.info("原始生成的SQL: {}", sql);

                // 1. 检查并解码Unicode转义字符
                if (containsUnicodeEscape(sql)) {
                    log.warn("检测到SQL中包含Unicode转义字符，正在解码");
                    sql = decodeUnicodeInSql(sql);
                    log.info("解码Unicode后的SQL: {}", sql);
                }

                // 2. 清理SQL：移除对music表的错误user_id条件
                sql = cleanSqlOfInvalidUserId(sql);
                log.info("清理错误条件后的SQL: {}", sql);

                // 3. 验证SQL安全性并执行查询
                if (isSimpleSelectQuery(sql)) {
                    Map<String, Object> conditions = parseConditionsFromSQL(sql);
                    log.info("解析出的查询条件: {}", conditions);

                    if (!conditions.isEmpty()) {
                        List<Map<String, Object>> queryData = agentMapper.safeQuery(conditions);
                        result.setData(queryData);
                        log.info("查询到数据条数: {}", queryData.size());
                    } else {
                        result.setError("无法安全执行该查询 - 未解析出有效条件");
                        log.warn("无法解析SQL条件: {}", sql);
                    }
                } else {
                    result.setError("仅支持安全的SELECT查询");
                    log.warn("不安全的SQL查询已被阻止: {}", sql);
                }
            } catch (Exception e) {
                String errorMsg = "数据库查询失败: " + e.getMessage();
                result.setError(errorMsg);
                log.error("数据库查询异常", e);
            }
        } else {
            log.info("无需生成SQL查询，用户查询可能不需要数据库数据");
        }

        log.info("SQL处理结果 - 原始描述: {}, 是否有错误: {}, 数据条数: {}",
                result.getOriginalPrompt(),
                result.getError() != null,
                result.getData().size());

        return result;
    }

    /**
     * 把 SQL 查询结果以 JSON 列表放进 &lt;music&gt;&lt;/music&gt; 标签，供前端解析生成音乐列表。
     * 无数据时返回空串（调用方据此不输出该标签）。
     * 字段用 camelCase，与音乐模块接口返回的音乐对象保持一致，前端可复用同一个类型。
     */
    private static String buildMusicTag(List<Map<String, Object>> data, String userId) {
        if (data == null || data.isEmpty()) {
            return "";
        }

        boolean isVip = true;
        try {
            isVip = agentMapper != null && agentMapper.isVipUser(userId) > 0;
        } catch (Exception e) {
            log.warn("查询会员状态失败，按非会员屏蔽播放地址: {}", e.getMessage());
            isVip = false;
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : data) {
            // SQL 已给下划线字段起驼峰别名（song_name AS songName），行内就是驼峰 key；
            // pick 里仍带上下划线旧列名做兜底
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", pick(row, "id"));
            item.put("songName", pick(row, "songName", "song_name"));
            item.put("authorName", pick(row, "authorName", "author_name"));
            item.put("albumName", pick(row, "albumName", "album_name"));
            item.put("cover", pick(row, "cover"));
            item.put("label", pick(row, "label"));
            item.put("duration", pick(row, "duration"));

            Object needVipRaw = pick(row, "needVip", "need_vip");
            boolean needVip = "1".equals(String.valueOf(needVipRaw));
            item.put("needVip", needVip ? 1 : 0);

            // B 方案：非会员遇到会员专享歌曲 -> localPlayUrl 为 null（用 localPreviewUrl 试听并弹购买提示）
            Object localPlayUrl = pick(row, "localPlayUrl", "local_play_url");
            if (!isVip && needVip) {
                localPlayUrl = null;
                item.put("isPreview", true);
            }
            item.put("localPlayUrl", localPlayUrl);
            item.put("localPreviewUrl", pick(row, "localPreviewUrl", "local_preview_url"));
            items.add(item);
        }

        try {
            String json = objectMapper.writeValueAsString(items);
            log.info("输出 <music> 标签: {} 首音乐", items.size());
            return "<music>" + json + "</music>";
        } catch (JsonProcessingException e) {
            log.error("生成 <music> 标签失败", e);
            return "";
        }
    }

    /**
     * 从查询结果行里取值：兼容 MyBatis 返回 snake_case 列名（mapUnderscoreToCamelCase 对 Map 结果不生效时）。
     */
    private static Object pick(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            if (row.containsKey(key)) {
                return row.get(key);
            }
        }
        for (String key : keys) {
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(key)) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }

    /**
     * 工具调用阶段：让大模型从工具清单里选一个工具 -> 服务端执行 -> 返回给用户的话术。
     * 返回 null 表示没有匹配到任何工具（调用方据此回复「只能回答与音乐相关的问题」）。
     */
    /**
     * 多工具调用（Spring AI 原生 tool calling）：把音乐工具 {@link AgentMusicTool} 和会员工具 {@link AgentPayTool} 交给模型，
     * ChatModel 内部会自动循环「模型 → 执行 tool_calls → 结果回填模型」，直到模型不再调用工具，
     * 因此一句话可以连续调用多个工具（创建收藏夹 → 查询歌曲 → 加入收藏夹）。
     *
     * <p>注意：Spring AI 1.1.x 的多步循环没有内置步数上限，这里靠提示词（最多 5 步）+ 工具描述约束；
     * 想硬控可把 chatModel 的 internalToolExecutionEnabled 置 false 后自己 while 循环。
     */
    /**
     * 工具调用阶段（流式）：执行过程中把「正在调用工具 / 工具结果」实时推给前端，
     * 最后再推最终回答（没有匹配到工具时推统一提示文案）。
     *
     * <p>实现：AgentToolContext 的进度回调写进 unicast Sink，ChatClient 调用放在 boundedElastic 线程上执行
     * （ChatModel 内部的多步循环是阻塞的），两边用 Flux.merge 合流；无论成功失败 finally 里都 complete Sink，
     * 避免流悬挂。
     */
    private static Flux<String> handleToolIntentStream(AgentParamsEntity params, ChatClient chatClient) {
        Sinks.Many<String> progress = Sinks.many().unicast().onBackpressureBuffer();
        Mono<String> answer = Mono.fromCallable(() -> {
            try {
                return handleToolIntent(params, chatClient, progress);
            } finally {
                progress.tryEmitComplete();
            }
        }).subscribeOn(Schedulers.boundedElastic());

        return Flux.merge(progress.asFlux(), answer.flux())
                .map(chunk -> chunk == null ? "" : chunk)
                .filter(chunk -> !chunk.isEmpty())
                .switchIfEmpty(Flux.just(SystemtConstants.AGENT_ONLY_MUSIC_REPLY))
                .onErrorResume(e -> {
                    log.error("工具调用阶段异常", e);
                    return Flux.just(formatErrorMessage(e, params.getLanguage()));
                });
    }

    /**
     * 多工具调用（Spring AI 原生 tool calling）：把音乐工具 {@link AgentMusicTool} 和会员工具 {@link AgentPayTool} 交给模型，
     * ChatModel 内部会自动循环「模型 → 执行 tool_calls → 结果回填模型」，直到模型不再调用工具，
     * 因此一句话可以连续调用多个工具（创建收藏夹 → 查询歌曲 → 加入收藏夹）。
     *
     * <p>注意：Spring AI 1.1.x 的多步循环没有内置步数上限，这里靠提示词（最多 5 步）+ 工具描述约束；
     * 想硬控可把 chatModel 的 internalToolExecutionEnabled 置 false 后自己 while 循环。
     *
     * <p>跨轮次工具上下文（上一轮查过的歌 / 操作过的收藏夹）从 MongoDB 恢复，本轮结束回写——
     * 「把刚才那些歌加到 xx 收藏夹」跨轮次也能用。
     */
    private static String handleToolIntent(AgentParamsEntity params, ChatClient chatClient, Sinks.Many<String> progress) {
        AgentToolContext toolCtx = null;
        try {
            // 跨轮次上下文（MongoDB，与 FastAPI 的 agent_context:{userId}:{chatId} 对齐）
            Map<String, Object> toolContext = mongoChatMemory == null
                    ? Collections.emptyMap()
                    : mongoChatMemory.getToolContext(params.getUserId(), params.getChatId());
            log.info("进入工具调用阶段（原生 tool calling，多步自动循环） - 用户: {}, 会话: {}, prompt: {}, 上一轮上下文: {}",
                    params.getUserId(), params.getChatId(), params.getPrompt(), toolContext);
            log.info("可用工具（音乐）: queryMusic/createFavoriteDirectory/addMusicToFavorite/deleteFavoriteDirectory/renameFavoriteDirectory/shareMusicToCircle"
                    + "；（会员）: queryVipPackages/getUserVipInfo/createVipOrder/payVipOrder"
                    + "；（单曲购买）: createMusicOrder/payMusicOrder");

            // 一次请求一个上下文，音乐工具与会员工具共用：工具间数据传递 / 进度输出 / 执行计数都在里面
            toolCtx = new AgentToolContext(params.getUserId(), toolContext, msg -> progress.tryEmitNext(msg));
            AgentMusicTool musicTools = new AgentMusicTool(params.getUserId(), agentMapper, toolCtx);
            AgentPayTool payTools = new AgentPayTool(params.getUserId(), agentMapper, payFeignClient, toolCtx);

            long started = System.currentTimeMillis();
            // 带上会话记忆：用户说「这首歌」时要能从上一轮的 <music> 标签里拿到歌曲 id
            String reply = chatClient.prompt()
                    .system(SystemtConstants.AGENT_TOOL_SYSTEM_PROMPT)
                    .user(params.getPrompt())
                    .tools(musicTools, payTools)
                    .advisors(advisorSpec -> {
                        advisorSpec.param("CHAT_ID", params.getChatId());
                        advisorSpec.param("USER_ID", params.getUserId());
                        advisorSpec.param(ChatMemory.CONVERSATION_ID,
                                MongoChatMemory.conversationId(params.getUserId(), params.getChatId()));
                    })
                    .call()
                    .content();
            log.info("原生工具调用结束（{}ms，实际执行工具 {} 次），回复: {}",
                    System.currentTimeMillis() - started, toolCtx.getExecutedToolCount(), reply);
            if (reply == null || reply.trim().isEmpty()) {
                return null;
            }
            // 工具调用过程中查过歌曲（queryMusic）-> 末尾追加 <music> 标签，与 FastAPI 侧一致
            String musicTag = buildMusicTag(toolCtx.getLastMusicRows(), params.getUserId());
            return musicTag.isEmpty() ? reply : reply + musicTag;
        } catch (Exception e) {
            log.error("工具调用处理失败", e);
            // 已经执行过工具（写操作可能已生效）：不能回落旧路径/统一提示，明确告知用户先确认
            if (toolCtx != null && toolCtx.getExecutedToolCount() > 0) {
                return "抱歉，本次操作处理过程中出现异常，已经执行的部分可能已生效，请先刷新确认后再重试。";
            }
            return null;
        } finally {
            // 上下文回写 MongoDB（即使中途异常，已执行的工具也要保留上下文）
            if (toolCtx != null && mongoChatMemory != null) {
                mongoChatMemory.saveToolContext(params.getUserId(), params.getChatId(), toolCtx.snapshot());
            }
        }
    }

    /**
     * 生成最终答案
     */
    private static Flux<String> generateFinalAnswer(
            AgentParamsEntity params,
            ChatClient chatClient,
            String systemPromptContent,
            SQLResult sqlResult
    ) {
        return Flux.create(sink -> {
            try {
                // 构建增强的系统提示
                String enhancedSystemPrompt = buildEnhancedSystemPrompt(systemPromptContent, params, sqlResult);

                // 构建用户消息（只包含用户原始查询）
                String userMessageContent = params.getPrompt();

                log.debug("增强后的系统提示长度: {}", enhancedSystemPrompt.length());
                log.debug("用户消息内容: {}", userMessageContent);

                // 创建系统消息和用户消息
                SystemMessage systemMessage = new SystemMessage(enhancedSystemPrompt);
                UserMessage userMessage = new UserMessage(userMessageContent);

                Prompt finalPrompt = new Prompt(List.of(systemMessage, userMessage));

                log.info("开始生成最终回答...");

                // 使用stream()获取流式响应
                chatClient.prompt(finalPrompt)
                        .advisors(advisorSpec -> {
                            advisorSpec.param("CHAT_ID", params.getChatId());
                            advisorSpec.param("USER_ID", params.getUserId());
                            // 会话记忆按「用户+会话」隔离（否则 MessageChatMemoryAdvisor 会用默认会话ID "default"）
                            advisorSpec.param(ChatMemory.CONVERSATION_ID,
                                    MongoChatMemory.conversationId(params.getUserId(), params.getChatId()));
                            if (params.getShowThink() != null && params.getShowThink()) {
                                advisorSpec.advisors(new SimpleLoggerAdvisor());
                            }
                        })
                        .stream()
                        .content()
                        .subscribe(
                                chunk -> {
                                    log.debug("发送响应分块: {}", chunk);
                                    sink.next(chunk);
                                },
                                error -> {
                                    log.error("生成回答时发生错误", error);
                                    sink.error(error);
                                },
                                () -> {
                                    log.info("回答生成完成");
                                    sink.complete();
                                }
                        );

            } catch (Exception e) {
                log.error("生成最终回答失败", e);
                sink.error(e);
            }
        });
    }

    /**
     * 构建增强的系统提示
     */
    private static String buildEnhancedSystemPrompt(String basePrompt, AgentParamsEntity params, SQLResult sqlResult) {
        StringBuilder enhanced = new StringBuilder();

        // 基本系统提示
        String cleanedBasePrompt = basePrompt;
        if (cleanedBasePrompt.contains("{userId}") || cleanedBasePrompt.contains("{queryType}")) {
            cleanedBasePrompt = cleanedBasePrompt
                    .replace("{userId}", params.getUserId() != null ? params.getUserId() : "未知用户")
                    .replace("{queryType}", params.getType() != null ? params.getType() : "音乐查询");
        }

        // 添加思考模式指令
        String thinkModeInstruction = "";
        if (params.getShowThink() != null && params.getShowThink()) {
            thinkModeInstruction = "请展示详细的思考过程，包括如何分析数据、如何组织回答等。";
        } else {
            thinkModeInstruction = "直接给出最终回答，不需要展示思考过程。";
        }

        if (cleanedBasePrompt.contains("{思考模式指令}")) {
            cleanedBasePrompt = cleanedBasePrompt.replace("{思考模式指令}", thinkModeInstruction);
        }

        enhanced.append(cleanedBasePrompt);
        enhanced.append("\n\n## 数据库查询结果：");

        if (sqlResult.getError() != null) {
            enhanced.append("\n查询失败: ").append(sqlResult.getError());
        } else if (sqlResult.getData().isEmpty() && sqlResult.getSql() != null && !sqlResult.getSql().isEmpty()) {
            enhanced.append("\n查询成功，但未找到相关数据");
            enhanced.append("\n生成的SQL: ").append(sqlResult.getSql());
        } else if (!sqlResult.getData().isEmpty()) {
            enhanced.append("\n查询成功，找到 ").append(sqlResult.getData().size()).append(" 条相关记录");

            // 展示部分数据作为上下文
            int displayCount = Math.min(sqlResult.getData().size(), 50);
            enhanced.append("\n\n以下是查询到的数据（显示前").append(displayCount).append("条）:");

            for (int i = 0; i < displayCount; i++) {
                Map<String, Object> record = sqlResult.getData().get(i);
                enhanced.append("\n\n记录 ").append(i + 1).append(":");

                // 格式化显示关键字段（SQL 已起驼峰别名，这里用驼峰 key，同时兼容下划线旧列名）
                appendFormattedField(record, "songName", "歌曲名称", enhanced);
                appendFormattedField(record, "authorName", "歌手", enhanced);
                appendFormattedField(record, "albumName", "专辑", enhanced);
                appendFormattedField(record, "language", "语言", enhanced);
                appendFormattedField(record, "publishDate", "发布日期", enhanced);
                appendFormattedField(record, "isHot", "是否热门", enhanced);
                appendFormattedField(record, "label", "标签", enhanced);
                appendFormattedField(record, "lyrics", "歌词片段", enhanced);
            }

            if (sqlResult.getData().size() > displayCount) {
                enhanced.append("\n\n... 还有").append(sqlResult.getData().size() - displayCount).append("条记录未完全显示。");
            }
        } else {
            enhanced.append("\n本次查询不需要数据库数据");
        }

        enhanced.append("\n\n## 回答要求：");
        enhanced.append("\n1. 基于以上数据回答用户的问题");
        enhanced.append("\n2. 如果数据充足，请提供详细的音乐信息");
        enhanced.append("\n3. 如果数据不足，请如实告知用户");
        enhanced.append("\n4. 使用友好、专业的语气");
        enhanced.append("\n5. 语言: ").append("zh".equals(params.getLanguage()) ? "中文" : "英文");

        // 转义大括号，防止被解析为模板占位符
        String result = enhanced.toString();
        return escapeTemplateBrackets(result);
    }

    private static void appendFormattedField(Map<String, Object> record, String key, String label, StringBuilder sb) {
        Object value = pick(record, key, toSnakeCase(key));
        if (value != null) {
            sb.append("\n  - ").append(label).append(": ").append(value.toString());
        }
    }

    private static void appendFormattedField(Map<String, Object> record, String key, String label, StringBuilder sb, int maxLength) {
        Object value = pick(record, key, toSnakeCase(key));
        if (value != null) {
            String text = value.toString();
            if (text.length() > maxLength) {
                text = text.substring(0, maxLength) + "...";
            }
            sb.append("\n  - ").append(label).append(": ").append(text);
        }
    }

    /** camelCase -> snake_case（SQL 起别名后行内是驼峰 key，这里兼容仍返回下划线列名的情况） */
    private static String toSnakeCase(String key) {
        StringBuilder snake = new StringBuilder();
        for (char c : key.toCharArray()) {
            if (Character.isUpperCase(c)) {
                snake.append('_').append(Character.toLowerCase(c));
            } else {
                snake.append(c);
            }
        }
        return snake.toString();
    }

    private static boolean isSimpleSelectQuery(String sql) {
        if (sql == null || sql.trim().isEmpty()) {
            return false;
        }

        String lower = sql.toLowerCase().trim();
        return lower.startsWith("select")
                && !lower.contains("insert")
                && !lower.contains("update")
                && !lower.contains("delete")
                && !lower.contains("drop")
                && !lower.contains("truncate")
                && !lower.contains("alter")
                && !lower.contains("create")
                && !lower.contains("exec")
                && !lower.contains("call")
                && !lower.contains("union");
    }

    private static Map<String, Object> parseConditionsFromSQL(String sql) {
        Map<String, Object> conditions = new HashMap<>();

        if (sql == null || sql.trim().isEmpty()) {
            return conditions;
        }

        // 先解码SQL中的Unicode字符
        String decodedSql = decodeUnicodeInSql(sql);

        // 支持的字段映射（数据库字段名 -> Java属性名）
        Map<String, String> fieldMapping = Map.of(
                "song_name", "songName",
                "author_name", "authorName",
                "album_name", "albumName",
                "language", "language",
                "label", "label"
        );

        // 处理 LIKE 条件 - 使用解码后的SQL
        for (String dbField : fieldMapping.keySet()) {
            // 匹配 LIKE '%值%' 的模式
            String patternStr = dbField + "\\s+LIKE\\s+'%([^']*)%'";
            Pattern pattern = Pattern.compile(patternStr, Pattern.CASE_INSENSITIVE);
            Matcher matcher = pattern.matcher(decodedSql);

            if (matcher.find()) {
                String value = matcher.group(1);
                // 进一步解码值中的Unicode（如果有）
                if (containsUnicodeEscape(value)) {
                    value = decodeUnicodeString(value);
                }
                conditions.put(fieldMapping.get(dbField), value);
                log.debug("解析到LIKE条件 - 字段: {}, 值: {}", dbField, value);
            }
        }

        // 处理等值条件 (e.g., is_hot = 1)
        if (decodedSql.matches("(?i).*\\bis_hot\\s*=\\s*\\d+.*")) {
            Pattern pattern = Pattern.compile("(?i)is_hot\\s*=\\s*(\\d+)");
            Matcher matcher = pattern.matcher(decodedSql);
            if (matcher.find()) {
                try {
                    int isHot = Integer.parseInt(matcher.group(1));
                    conditions.put("isHot", isHot);
                    log.debug("解析到is_hot条件: {}", isHot);
                } catch (NumberFormatException e) {
                    log.warn("无法解析is_hot的值: {}", matcher.group(1));
                }
            }
        }

        // 处理 language = 'xxx'
        Pattern langPattern = Pattern.compile("(?i)language\\s*=\\s*'([^']+)'");
        Matcher langMatcher = langPattern.matcher(decodedSql);
        if (langMatcher.find()) {
            String language = langMatcher.group(1);
            // 解码可能的Unicode
            if (containsUnicodeEscape(language)) {
                language = decodeUnicodeString(language);
            }
            conditions.put("language", language);
            log.debug("解析到language条件: {}", language);
        }

        return conditions;
    }

    private static String formatErrorMessage(Throwable error, String language) {
        String message = error.getMessage();
        if (message == null) {
            message = "未知错误";
        }

        if ("en".equals(language)) {
            return "Sorry, an error occurred while processing your request: " + message;
        } else {
            return "抱歉，处理您的请求时发生错误：" + message;
        }
    }

    /**
     * 转义模板字符串中的大括号
     */
    private static String escapeTemplateBrackets(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }

        if (input.contains("{{") || input.contains("}}")) {
            return input; // 已经转义过了
        }

        return input.replace("{", "{{").replace("}", "}}");
    }

    /**
     * 检查字符串是否包含Unicode转义
     */
    private static boolean containsUnicodeEscape(String str) {
        return str != null && (str.contains("\\u") || str.contains("\\\\u"));
    }

    /**
     * 解码SQL中的Unicode转义字符
     */
    private static String decodeUnicodeInSql(String sql) {
        if (sql == null || sql.isEmpty()) {
            return sql;
        }

        // 处理双反斜杠的情况
        String normalized = sql.replace("\\\\u", "\\u");

        Pattern unicodePattern = Pattern.compile("\\\\u([0-9a-fA-F]{4})");
        Matcher matcher = unicodePattern.matcher(normalized);

        StringBuffer decoded = new StringBuffer();
        while (matcher.find()) {
            try {
                String hex = matcher.group(1);
                int codePoint = Integer.parseInt(hex, 16);
                char[] chars = Character.toChars(codePoint);
                matcher.appendReplacement(decoded, new String(chars));
            } catch (Exception e) {
                matcher.appendReplacement(decoded, matcher.group());
            }
        }
        matcher.appendTail(decoded);

        String decodedSql = decoded.toString();

        // 特别处理LIKE语句中的内容
        Pattern likePattern = Pattern.compile("LIKE\\s+'([^']*)'", Pattern.CASE_INSENSITIVE);
        matcher = likePattern.matcher(decodedSql);

        StringBuffer finalSql = new StringBuffer();
        while (matcher.find()) {
            String likeContent = matcher.group(1);
            if (containsUnicodeEscape(likeContent)) {
                String decodedLike = decodeUnicodeString(likeContent);
                matcher.appendReplacement(finalSql, "LIKE '" + decodedLike + "'");
            } else {
                matcher.appendReplacement(finalSql, matcher.group());
            }
        }
        matcher.appendTail(finalSql);

        return finalSql.toString();
    }

    /**
     * 解码字符串中的Unicode转义字符
     */
    private static String decodeUnicodeString(String str) {
        if (str == null || !containsUnicodeEscape(str)) {
            return str;
        }

        String normalized = str.replace("\\\\u", "\\u");
        Pattern pattern = Pattern.compile("\\\\u([0-9a-fA-F]{4})");
        Matcher matcher = pattern.matcher(normalized);

        StringBuffer decoded = new StringBuffer();
        while (matcher.find()) {
            try {
                String hex = matcher.group(1);
                int codePoint = Integer.parseInt(hex, 16);
                char[] chars = Character.toChars(codePoint);
                matcher.appendReplacement(decoded, new String(chars));
            } catch (Exception e) {
                matcher.appendReplacement(decoded, matcher.group());
            }
        }
        matcher.appendTail(decoded);

        return decoded.toString();
    }

    /**
     * 清理SQL，移除对music表的不正确user_id条件
     */
    private static String cleanSqlOfInvalidUserId(String sql) {
        String cleaned = sql.trim();
        String lowerSql = cleaned.toLowerCase();

        if (lowerSql.contains("from music") && lowerSql.contains("user_id")) {
            log.warn("检测到SQL中包含错误的user_id条件，正在进行清理");

            cleaned = cleaned.replaceAll("(?i)\\s+AND\\s+user_id\\s*=\\s*'[^']*'", "");
            cleaned = cleaned.replaceAll("(?i)\\s+AND\\s+user_id\\s*=\\s*\"[^\"]*\"", "");

            if (cleaned.matches("(?i).*WHERE\\s+user_id\\s*=.*")) {
                cleaned = cleaned.replaceAll("(?i)WHERE\\s+user_id\\s*=\\s*'[^']*'\\s*", "WHERE 1=1 ");
                cleaned = cleaned.replaceAll("(?i)WHERE\\s+user_id\\s*=\\s*\"[^\"]*\"\\s*", "WHERE 1=1 ");
            }

            cleaned = cleaned.replaceAll("(?i)\\s+WHERE\\s+1=1\\s+WHERE", " WHERE");
            cleaned = cleaned.replaceAll("(?i)\\s+WHERE\\s+WHERE", " WHERE");

            cleaned = cleaned.trim();

            if (cleaned.endsWith("WHERE 1=1")) {
                cleaned = cleaned.substring(0, cleaned.length() - 9).trim();
            }

            log.info("清理错误user_id条件后的SQL: {}", cleaned);
        }

        return cleaned;
    }

    private static class SQLResult {
        private String originalPrompt;
        private String sql;
        private List<Map<String, Object>> data;
        private String error;
        /** search=查询类（走 SQL + <music> 标签）/ tool=操作类（交给工具）/ none=与音乐无关 */
        private String action;

        public String getOriginalPrompt() { return originalPrompt; }
        public void setOriginalPrompt(String originalPrompt) { this.originalPrompt = originalPrompt; }
        public String getSql() { return sql; }
        public void setSql(String sql) { this.sql = sql; }
        public List<Map<String, Object>> getData() { return data; }
        public void setData(List<Map<String, Object>> data) { this.data = data; }
        public String getError() { return error; }
        public void setError(String error) { this.error = error; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }

        @Override
        public String toString() {
            return "SQLResult{" +
                    "originalPrompt='" + originalPrompt + '\'' +
                    ", action='" + action + '\'' +
                    ", sql='" + sql + '\'' +
                    ", dataSize=" + (data != null ? data.size() : 0) +
                    ", error='" + error + '\'' +
                    '}';
        }
    }
}