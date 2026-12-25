package com.ai.codeplatform.model.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * AI 展示消息中的一个有序分段：thinking（深度思考）、content（正文）或 tool（工具调用）。
 * 思考段与工具详情只用于前端展示，不参与模型记忆回放。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChatHistoryBlockVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** thinking / content / tool */
    private String type;

    /** 该分段文本（tool 块为一行摘要） */
    private String text;

    /** 工具英文名（仅 tool 块，如 writeFile / modifyFile / buildVueProject） */
    private String toolName;

    /** 工具执行状态 success / fail / pending（仅 tool 块） */
    private String status;

    /** 工具详情 Markdown（仅 tool 块，前端默认折叠） */
    private String detail;
}
