package com.ai.codeplatform.ai.model.message;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 生成失败消息。
 *
 * 与浏览器层的 network error 区分：这个帧能到达前端，说明服务端仍在正常推送，
 * 失败发生在模型侧（限流、超时、上游 5xx 等）。前端据此给出准确文案，
 * 而不是一律提示"网络错误"。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
public class StreamErrorMessage extends StreamMessage {

    /** 失败原因（已脱敏、可直接展示给用户） */
    private String data;

    /** 失败类型标识，便于前端差异化处理；目前只有 MODEL_ERROR */
    private String code;

    public StreamErrorMessage(String code, String data) {
        super(StreamMessageTypeEnum.ERROR.getValue());
        this.code = code;
        this.data = data;
    }
}