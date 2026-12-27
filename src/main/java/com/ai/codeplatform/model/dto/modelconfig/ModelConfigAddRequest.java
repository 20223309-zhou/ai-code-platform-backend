package com.ai.codeplatform.model.dto.modelconfig;

import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/**
 * 新增用户模型配置请求。
 */
@Data
public class ModelConfigAddRequest implements Serializable {

    /** 配置名（同用户内唯一，展示用） */
    private String name;

    /** 协议类型，缺省 openai-compatible */
    private String provider;

    /** 接口 Base URL */
    private String baseUrl;

    /** API Key（明文，仅本次请求传输，落库前加密） */
    private String apiKey;

    /** 模型名 */
    private String modelName;

    /** 可选模型参数（temperature / maxTokens / timeoutSeconds / thinking 等） */
    private Map<String, Object> options;

    /** 是否设为该用户默认模型 */
    private Boolean isDefault;
}
