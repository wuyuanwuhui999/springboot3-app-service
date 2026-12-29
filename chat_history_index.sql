-- ============================================================================
-- agent 聊天历史：会话列表（getChatSessionList）+ 会话详情（getChatHistoryDetail）
-- chat_history 原来只有主键索引，按 user_id + tenant_id + chat_id + create_time 过滤/分组会全表扫
-- 两个项目（Spring Boot / FastAPI）共用同一套索引
-- ============================================================================

-- 会话列表：WHERE user_id=? AND tenant_id='music' GROUP BY chat_id ORDER BY MAX(create_time) DESC
-- 会话详情：WHERE user_id=? AND chat_id=? AND tenant_id='music' ORDER BY create_time ASC, id ASC
CREATE INDEX idx_chat_history_user_tenant_chat_time
    ON chat_history (user_id, tenant_id, chat_id, create_time);

-- 会话列表按最后对话时间倒序分页（同一用户最近会话优先命中）
CREATE INDEX idx_chat_history_user_tenant_time
    ON chat_history (user_id, tenant_id, create_time);
