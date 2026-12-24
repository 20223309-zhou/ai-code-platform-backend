-- =============================================================================
--  2026-11-22  sys_operation_log 增加 AI 用量字段
--
--  背景：原来日志只记了"操作说明 / 耗时 / 状态"，看不到一次生成用了哪个模型、
--        烧了多少 token。字段由 AiUsageContext 在流结束时带给 LogInterceptor 落库。
--
--  说明：
--    * 只在 /app/chat/gen/code 这类 AI 生成接口上有值，其他接口为 NULL
--    * 生成被中断（用户点停止）或失败时也为 NULL —— 模型没有返回最终 usage
--    * 如果提示 Duplicate column name，说明已经执行过，可忽略
-- =============================================================================

ALTER TABLE `sys_operation_log`
  ADD COLUMN `modelName`    varchar(64) NULL DEFAULT NULL COMMENT '本次使用的AI模型名' AFTER `status`,
  ADD COLUMN `inputTokens`  int         NULL DEFAULT NULL COMMENT '提示词侧token数'   AFTER `modelName`,
  ADD COLUMN `outputTokens` int         NULL DEFAULT NULL COMMENT '生成侧token数'     AFTER `inputTokens`,
  ADD COLUMN `totalTokens`  int         NULL DEFAULT NULL COMMENT '合计token数'       AFTER `outputTokens`,
  ADD COLUMN `modelRounds`  int         NULL DEFAULT NULL COMMENT '模型调用轮次：1=单轮无工具' AFTER `totalTokens`,
  ADD COLUMN `usagePartial` tinyint(1)  NOT NULL DEFAULT 0 COMMENT '1=中断时的部分用量，数字偏小' AFTER `modelRounds`;
