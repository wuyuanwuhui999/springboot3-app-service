package com.player.agent.service;

import com.player.agent.entity.AgentParamsEntity;
import com.player.common.entity.ResultEntity;
import reactor.core.publisher.Flux;


public interface IAgentService {
    ResultEntity getChatHistory(String userId,int pageNum,int pageSize);

    ResultEntity getModelList();

    /**
     * Agent 对话（HTTP 流式，唯一对话入口；WebSocket 接口已移除）
     *
     * @param userId            当前登录用户（由网关 X-User-Id 透传）
     * @param agentParamsEntity 聊天参数（prompt / chatId / modelId / showThink / type / language）
     * @return 流式返回的回答文本（先工具调用进度，再最终回答）
     */
    Flux<String> chat(String userId, AgentParamsEntity agentParamsEntity);
}
