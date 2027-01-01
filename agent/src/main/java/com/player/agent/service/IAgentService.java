package com.player.agent.service;

import com.player.agent.entity.AgentParamsEntity;
import com.player.common.entity.ResultEntity;
import reactor.core.publisher.Flux;


public interface IAgentService {
    /** 会话列表（按 chat_id 分组，每个会话一条，分页；total 为会话数） */
    ResultEntity getChatSessionList(String userId, int pageNum, int pageSize);

    /** 会话详情（某个 chatId 的多轮对话，按时间正序分页；total 为该会话轮次数） */
    ResultEntity getChatHistoryDetail(String userId, String chatId, int pageNum, int pageSize);

    ResultEntity getModelList();

    /**
     * Agent 对话（HTTP 流式，唯一对话入口；WebSocket 接口已移除）
     *
     * @param userId            当前登录用户（由网关 X-User-Id 透传）
     * @param agentParamsEntity 聊天参数（prompt / chatId / modelId / type / language）；流式固定禁用思考、tenant_id 固定 music
     * @return 流式返回的回答文本（先工具调用进度，再最终回答）
     */
    Flux<String> chat(String userId, AgentParamsEntity agentParamsEntity);
}
