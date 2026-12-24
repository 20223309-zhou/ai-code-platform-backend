-- ============================================================
-- 2026-10-29  新增 announcement 公告表
-- 用途：管理员发布公告，用户进站弹窗提醒（正文按 Markdown 渲染）
-- ============================================================
--
-- 【执行位置】只在主库执行！
--   读写分离配置里 master 与 slave 是真实的 MySQL 主从复制对
--   （见 src/main/resources/sharding-pro.yml / sharding-dev.yml），
--   在主库执行 DDL 后，从库会由复制自动同步。
--   往从库再执行一遍会报 "Table already exists"，而且从库通常只读。
--
--   开发环境主库：192.168.100.100:3308
--   生产环境主库：150.158.92.249:3308   （账号密码见 sharding-pro.yml）
--
-- 【幂等性】用了 IF NOT EXISTS，重复执行不会报错。
--

CREATE TABLE IF NOT EXISTS `announcement` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'id',
  `title` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '公告标题',
  `content` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '公告正文（Markdown）',
  `level` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'INFO' COMMENT '级别：INFO / WARNING / SUCCESS',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '状态：0草稿 1已发布 2已下线',
  `topFlag` tinyint NOT NULL DEFAULT 0 COMMENT '是否置顶：0否 1是',
  `publishTime` datetime NULL DEFAULT NULL COMMENT '发布时间，空表示立即',
  `expireTime` datetime NULL DEFAULT NULL COMMENT '过期时间，空表示长期有效',
  `createUserId` bigint NOT NULL COMMENT '发布人 id',
  `createTime` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updateTime` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `isDelete` tinyint NOT NULL DEFAULT 0 COMMENT '是否删除：0否 1是',
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `idx_visible`(`status` ASC, `publishTime` ASC, `expireTime` ASC) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '公告' ROW_FORMAT = Dynamic;
