-- ============================================================
-- 2026-10-29  签到与积分体系
-- 用途：每日签到得 1 积分，1 积分兑换 1 次生成额度（user.quota + 1）
-- ============================================================
--
-- 【执行位置】只在主库执行！
--   读写分离配置里 master 与 slave 是真实的 MySQL 主从复制对，
--   在主库执行 DDL 后从库由复制自动同步；往从库执行会报错且从库只读。
--
--   开发环境主库：192.168.100.100:3308
--   生产环境主库：150.158.92.249:3308   （账号密码见 sharding-pro.yml）
--
-- 【幂等性】用了 IF NOT EXISTS，重复执行不会报错。
--
-- 【设计说明】
--   1. 积分账户独立成表而不是给 user 加字段：流水需要 balanceAfter 对账，
--      以后要加「管理员调账」「活动赠分」时单字段撑不住。
--   2. userSignIn 的唯一索引 (userId, signDate) 是防重复签到的最终防线，
--      并发下靠它兜底，不要只靠"先查后插"。
--   3. signDate 用 DATE 类型且按 Asia/Shanghai 取日期 ——
--      服务器若跑在 UTC，用 LocalDate.now() 会让早上 8 点前签到算到前一天。
--

CREATE TABLE IF NOT EXISTS `userPointAccount` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'id',
  `userId` bigint NOT NULL COMMENT '用户 id',
  `balance` int NOT NULL DEFAULT 0 COMMENT '当前积分余额',
  `totalEarned` int NOT NULL DEFAULT 0 COMMENT '累计获得积分（只增不减）',
  `createTime` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updateTime` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `uk_userId`(`userId` ASC) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '用户积分账户' ROW_FORMAT = Dynamic;

CREATE TABLE IF NOT EXISTS `userSignIn` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'id',
  `userId` bigint NOT NULL COMMENT '用户 id',
  `signDate` date NOT NULL COMMENT '签到日期（Asia/Shanghai）',
  `rewardPoint` int NOT NULL DEFAULT 1 COMMENT '本次获得积分',
  `createTime` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '签到时间',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `uk_user_date`(`userId` ASC, `signDate` ASC) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '用户签到记录' ROW_FORMAT = Dynamic;

CREATE TABLE IF NOT EXISTS `pointRecord` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'id',
  `userId` bigint NOT NULL COMMENT '用户 id',
  `type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '类型：SIGN_IN 签到 / EXCHANGE 兑换 / ADMIN_ADJUST 管理员调整',
  `amount` int NOT NULL COMMENT '变动数量，正数为获得，负数为消耗',
  `balanceAfter` int NOT NULL COMMENT '变动后余额（用于对账）',
  `remark` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT NULL COMMENT '备注',
  `createTime` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `idx_user_time`(`userId` ASC, `createTime` ASC) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '积分流水' ROW_FORMAT = Dynamic;
