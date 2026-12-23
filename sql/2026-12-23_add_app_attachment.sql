-- =============================================================================
--  2026-12-23  新增 app_attachment 附件留痕表
--
--  背景：此前用户上传的图片 / 文本附件全部揉进 chat_history(_original).message 的
--        JSON 里，既不单独留痕（查不到"某用户/某应用传过哪些文件"），原始文件名也丢失，
--        前端也无法干净地展示"我上传了什么"。本表把附件独立登记，并记录它挂在哪条
--        用户提示词上：
--          * chatHistoryId           -> chat_history 里那条 user 消息（前端展示用）
--          * chatHistoryOriginalId   -> chat_history_original 里那条 user 消息（记忆回放用）
--        两者是同一句提示词的两份落库，回放/展示各读一份，故都记。
--
--  说明：
--    * 图片存 url（COS 地址）；文本附件存 content（解码后的纯文本）
--    * status: used=已随消息发送（当前直接发送路径只有这个值，预留 unused 供"上传即登记"两阶段用）
--    * 如果提示 Duplicate table / Duplicate column，说明已经执行过，可忽略
-- =============================================================================

CREATE TABLE IF NOT EXISTS `app_attachment` (
  `id`                    bigint       NOT NULL COMMENT 'id（雪花）',
  `appId`                 bigint       NOT NULL COMMENT '应用id',
  `userId`                bigint       NOT NULL COMMENT '上传用户id',
  `chatHistoryId`         bigint       NULL DEFAULT NULL COMMENT '关联的 chat_history 行id（前端展示）',
  `chatHistoryOriginalId` bigint       NULL DEFAULT NULL COMMENT '关联的 chat_history_original 行id（记忆回放）',
  `fileName`              varchar(255) NOT NULL COMMENT '原始文件名',
  `fileType`              varchar(16)  NOT NULL COMMENT '类型：image / md / markdown / txt 等',
  `mimeType`              varchar(64)  NULL DEFAULT NULL COMMENT 'MIME 类型',
  `fileSize`              bigint       NOT NULL DEFAULT 0 COMMENT '文件大小（字节）',
  `url`                   varchar(512) NULL DEFAULT NULL COMMENT '图片的 COS 访问地址',
  `content`               longtext     NULL COMMENT '文本附件内容（图片为 NULL）',
  `status`                varchar(16)  NOT NULL DEFAULT 'used' COMMENT '状态：unused / used',
  `isDelete`              tinyint      NOT NULL DEFAULT 0 COMMENT '是否删除',
  `createTime`            datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updateTime`            datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `idx_appId` (`appId` ASC) USING BTREE,
  INDEX `idx_userId` (`userId` ASC) USING BTREE,
  INDEX `idx_chatHistoryId` (`chatHistoryId` ASC) USING BTREE,
  INDEX `idx_chatHistoryOriginalId` (`chatHistoryOriginalId` ASC) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '用户上传附件' ROW_FORMAT = Dynamic;
