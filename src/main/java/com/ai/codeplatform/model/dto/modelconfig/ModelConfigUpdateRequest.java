package com.ai.codeplatform.model.dto.modelconfig;

import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/**
 * 更新用户模型配置请求。
 *
 * apiKey 留空表示不修改；其余字段为 null 表示不修改。
 */
@Data
public class ModelConfigUpdateRequest implements Serializable {

    /** 配置 id */
    private Long id;

    /** 配置名 */
    private String name;

    /** 协议类型 */
    private String provider;

    /** 接口 Base URL */
    private String baseUrl;

    /** 新的 API Key；为空表示沿用原 Key */
    private String apiKey;

    /** 模型名 */
    private String modelName;

    /** 模型参数（传入即整体覆盖；传 null 不修改） */
    private Map<String, Object> options;

    /** 是否设为默认模型 */
    private Boolean isDefault;
}
