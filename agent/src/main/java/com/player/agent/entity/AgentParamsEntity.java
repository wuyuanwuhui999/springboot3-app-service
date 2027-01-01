package com.player.agent.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * Agent 流式对话入参（/service/agent/chat）。
 * <p>
 * 注意（2026-01）：{@code showThink}、{@code tenantId} 参数已移除 ——
 * 流式对话固定<b>禁用思考模式</b>（不返回思考过程），{@code tenant_id} 固定写死为 {@code music}
 * （chat_history 落库 / 会话查询都只认这个租户）。老客户端多传的字段会被 Jackson 忽略，不影响调用。
 */
@Data
public class AgentParamsEntity {
    @Schema(description = "提示词")
    private String prompt;

    @Schema(description = "会话id")
    private String chatId;

    @Schema(description = "模型id")
    private String modelId;

    @Schema(description = "类型，document:文档，db：数据库")
    private String type;

    @Schema(description = "语言，zh/cn")
    private String language;

    @Schema(description = "用户ID")
    private String userId;
}