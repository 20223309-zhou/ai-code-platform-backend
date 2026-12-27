package com.ai.codeplatform.model.vo;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 用户自定义模型配置视图对象（不含 API Key 明文，只含脱敏串）。
 */
@Data
public class ModelConfigVO implements Serializable {

    private Long id;

    /** 配置名 */
    private String name;

    /** 协议类型 */
    private String provider;

    /** 接口 Base URL */
    private String baseUrl;

    /** API Key 脱敏展示 */
    private String apiKeyMasked;

    /** 模型名 */
    private String modelName;

    /** 模型参数 */
    private Map<String, Object> options;

    /** 探测到的能力 */
    private Map<String, Object> capabilities;

    /** 是否默认配置 */
    private Boolean isDefault;

    /** 状态：active / invalid */
    private String status;

    /** 最近一次测试时间 */
    private LocalDateTime lastCheckAt;

    /** 最近一次测试耗时（毫秒） */
    private Integer lastLatencyMs;

    /** 最近一次失败原因（脱敏） */
    private String lastError;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
