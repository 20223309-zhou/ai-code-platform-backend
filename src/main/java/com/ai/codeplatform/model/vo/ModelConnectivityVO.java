package com.ai.codeplatform.model.vo;

import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/**
 * 模型连通性测试结果。
 */
@Data
public class ModelConnectivityVO implements Serializable {

    /** 是否连通且可用 */
    private Boolean ok;

    /** 上游 HTTP 状态码（网络层失败时为 null） */
    private Integer httpStatus;

    /** 总耗时（毫秒） */
    private Long latencyMs;

    /** 失败分类码：AUTH_FAILED / NOT_FOUND / RATE_LIMITED / TIMEOUT / NETWORK_ERROR / UPSTREAM_ERROR / BAD_REQUEST 等 */
    private String errorCode;

    /** 面向用户的脱敏提示 */
    private String message;

    /** 深度探测结果（probeCapabilities=true 时返回）：streaming / toolCalling / thinking / thinkingField / usage */
    private Map<String, Object> capabilities;
}
