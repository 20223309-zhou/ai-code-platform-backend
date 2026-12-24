package com.ai.codeplatform.model.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * AI 展示消息中的一个有序分段：thinking（深度思考）或 content（正文/工具展示）。
 * 思考段只用于前端展示，不参与模型记忆回放。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChatHistoryBlockVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** thinking / content */
    private String type;

    /** 该分段文本 */
    private String text;
}
