package com.ai.codeplatform.ai.model.message;

import lombok.Getter;

/**
 * 流式消息类型枚举
 */
@Getter
public enum StreamMessageTypeEnum {

    AI_RESPONSE("ai_response", "AI响应"),
    THINKING("thinking", "思考过程"),
    TOOL_REQUEST("tool_request", "工具请求"),
    TOOL_EXECUTED("tool_executed", "工具执行结果"),
    /**
     * 中断哨兵：服务端主动取消时由 Facade 在 complete 之前发出，不展示给前端。
     * 没有它，下游收到的「取消」和「正常写完」完全一样，无法落库打标记、也没法补对话记忆。
     */
    INTERRUPTED("interrupted", "生成被中断"),

    /**
     * 错误帧：模型侧异常（限流、超时、上游 5xx 等）由 Facade 发出后正常 complete。
     *
     * 为什么不用 sink.error：error 会让连接异常终止，最后一帧可能来不及 flush，
     * 前端只能看到浏览器层的 "network error"，无法区分是模型挂了还是网断了。
     * 走正常帧 + complete，前端能拿到确切的失败原因；数据库落库由 handler 收到该帧后处理。
     */
    ERROR("error", "生成失败");

    private final String value;
    private final String text;

    StreamMessageTypeEnum(String value, String text) {
        this.value = value;
        this.text = text;
    }

    /**
     * 根据值获取枚举
     */
    public static StreamMessageTypeEnum getEnumByValue(String value) {
        for (StreamMessageTypeEnum typeEnum : values()) {
            if (typeEnum.getValue().equals(value)) {
                return typeEnum;
            }
        }
        return null;
    }
}
