package com.ai.codeplatform.model.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户端可见的对话历史。
 * <p>
 * 相比直接返回 {@code ChatHistory} 实体，这里做了两件事：
 * <ul>
 *   <li>把 user 消息里的<b>附件全文</b>剥出来，只保留用户原话 {@link #text}，
 *       避免前端把整段附件正文渲染成一屏乱码；附件以 {@link #attachments} 单独列出</li>
 *   <li>AI 消息原样放在 {@link #text}</li>
 * </ul>
 * 附件正文仍在库、在记忆里，只是不通过列表接口一次性吐给前端。
 */
@Data
public class ChatHistoryVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;

    private Long appId;

    private Long userId;

    /** user / ai */
    private String messageType;

    /** 用户原话（user）或 AI 回复全文（ai） */
    private String text;

    /** 该条用户提示词挂载的附件（仅 user 消息有，ai 为空数组） */
    private List<AttachmentVO> attachments;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}