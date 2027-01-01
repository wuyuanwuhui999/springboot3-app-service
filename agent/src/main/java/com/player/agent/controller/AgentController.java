package com.player.agent.controller;

import com.player.common.entity.ResultEntity;
import com.player.agent.entity.AgentParamsEntity;
import com.player.agent.service.IAgentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

@RequestMapping(value="/service/agent")
@RestController
public class AgentController {

    @Autowired
    private IAgentService agentService;

    /**
     * Agent 对话（HTTP 流式）
     * 唯一对话入口（WebSocket 接口已移除）：入参 prompt / chatId / modelId / type / language；
     * 流式对话固定禁用思考模式、tenant_id 固定写死为 music（不再接收 showThink / tenantId）；
     * 用户身份由网关解析 token 后通过 X-User-Id 透传。
     */
    @PostMapping(value = "/chat", produces = "text/html;charset=utf-8")
    public Flux<String> chat(
            @RequestHeader("X-User-Id") String userId,
            @RequestBody AgentParamsEntity agentParamsEntity
    ){
        return agentService.chat(userId, agentParamsEntity);
    }

    /**
     * 会话列表：按 chat_id 分组，每个会话一条（标题 / 最后提问 / 最后对话时间 / 轮次数），按最后对话时间倒序分页；
     * total 为会话数。只查当前用户 tenant_id='music' 的聊天历史。
     */
    @GetMapping("/getChatSessionList")
    public ResultEntity getChatSessionList(
            @RequestHeader("X-User-Id") String userId,
            @RequestParam("pageNum") int pageNum,
            @RequestParam("pageSize") int pageSize
    ){
        return agentService.getChatSessionList(userId, pageNum, pageSize);
    }

    /**
     * 会话详情：某个 chatId 下的多轮对话（按时间正序分页，total 为该会话轮次数）。
     * 只查当前用户 tenant_id='music' 的聊天历史。
     */
    @GetMapping("/getChatHistoryDetail")
    public ResultEntity getChatHistoryDetail(
            @RequestHeader("X-User-Id") String userId,
            @RequestParam("chatId") String chatId,
            @RequestParam(value = "pageNum", required = false, defaultValue = "1") int pageNum,
            @RequestParam(value = "pageSize", required = false, defaultValue = "20") int pageSize
    ){
        return agentService.getChatHistoryDetail(userId, chatId, pageNum, pageSize);
    }
}
