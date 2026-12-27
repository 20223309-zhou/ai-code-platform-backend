package com.ai.codeplatform.model.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import com.mybatisflex.core.keygen.KeyGenerators;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 用户自定义模型配置 实体类。
 *
 * API Key 只保存 AES-256-GCM 密文与脱敏串，明文不落库、不返回前端。
 * 表结构见 sql/2026-12-27_add_user_model_config.sql。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("user_model_config")
public class UserModelConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** id（雪花） */
    @Id(keyType = KeyType.Generator, value = KeyGenerators.snowFlakeId)
    private Long id;

    /** 所属用户 id */
    @Column("userId")
    private Long userId;

    /** 配置名（同用户内唯一） */
    @Column("name")
    private String name;

    /** 协议类型：openai-compatible */
    @Column("provider")
    private String provider;

    /** 接口 Base URL */
    @Column("baseUrl")
    private String baseUrl;

    /** API Key 密文 */
    @Column("apiKeyCipher")
    private String apiKeyCipher;

    /** API Key 脱敏串 */
    @Column("apiKeyMasked")
    private String apiKeyMasked;

    /** 模型名 */
    @Column("modelName")
    private String modelName;

    /** 模型参数 JSON */
    @Column("optionsJson")
    private String optionsJson;

    /** 探测到的能力 JSON */
    @Column("capabilitiesJson")
    private String capabilitiesJson;

    /** 是否默认 */
    @Column("isDefault")
    private Integer isDefault;

    /** 状态：active / invalid */
    @Column("status")
    private String status;

    /** 最近一次测试时间 */
    @Column("lastCheckAt")
    private LocalDateTime lastCheckAt;

    /** 最近一次测试耗时（毫秒） */
    @Column("lastLatencyMs")
    private Integer lastLatencyMs;

    /** 最近一次失败原因（脱敏） */
    @Column("lastError")
    private String lastError;

    /** 是否删除 */
    @Column(value = "isDelete", isLogicDelete = true)
    private Integer isDelete;

    /** 创建时间 */
    @Column("createTime")
    private LocalDateTime createTime;

    /** 更新时间 */
    @Column("updateTime")
    private LocalDateTime updateTime;
}
