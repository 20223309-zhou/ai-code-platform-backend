-- 2026-12-27 用户自定义模型配置
-- 一个用户可维护多条「连接 + 模型」配置，供生成时选择；与平台模型互不影响。
-- apiKey 仅存 AES-256-GCM 密文与脱敏串，明文永不落库、不回传前端。
CREATE TABLE IF NOT EXISTS `user_model_config` (
  `id`               bigint       NOT NULL COMMENT 'id（雪花）',
  `userId`           bigint       NOT NULL COMMENT '所属用户 id',
  `name`             varchar(64)  NOT NULL COMMENT '配置名（用户自定义，同用户内唯一）',
  `provider`         varchar(32)  NOT NULL DEFAULT 'openai-compatible' COMMENT '协议类型，当前仅 openai-compatible',
  `baseUrl`          varchar(512) NOT NULL COMMENT '接口 Base URL（如 https://api.example.com/v1）',
  `apiKeyCipher`     varchar(1024) NOT NULL COMMENT 'API Key 密文（AES-256-GCM，v1:base64(iv||ciphertext)）',
  `apiKeyMasked`     varchar(64)  NOT NULL COMMENT 'API Key 脱敏串（仅用于展示）',
  `modelName`        varchar(128) NOT NULL COMMENT '模型名',
  `optionsJson`      text         NULL COMMENT '模型参数 JSON（temperature/topP/maxTokens/timeoutSeconds/thinking 等）',
  `capabilitiesJson` varchar(512) NULL COMMENT '探测到的能力 JSON（streaming/toolCalling/thinking/thinkingField/usage）',
  `isDefault`        tinyint      NOT NULL DEFAULT 0 COMMENT '是否为该用户的默认模型配置',
  `status`           varchar(16)  NOT NULL DEFAULT 'active' COMMENT '状态：active / invalid（探测鉴权失败时置 invalid）',
  `lastCheckAt`      datetime     NULL COMMENT '最近一次连通性测试时间',
  `lastLatencyMs`    int          NULL COMMENT '最近一次连通性测试耗时（毫秒）',
  `lastError`        varchar(512) NULL COMMENT '最近一次失败原因（脱敏）',
  `isDelete`         tinyint      NOT NULL DEFAULT 0 COMMENT '是否删除',
  `createTime`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updateTime`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_userId` (`userId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户自定义模型配置';
