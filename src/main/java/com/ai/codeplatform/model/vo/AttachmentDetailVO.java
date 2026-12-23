package com.ai.codeplatform.model.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 附件详情（含文本全文）。
 * 与 {@link AttachmentVO} 的区别：列表接口不吐正文，避免一次拉历史把所有附件全文都带出来；
 * 用户点开某个附件时才走详情接口取这一条的 {@link #content}。
 */
@Data
public class AttachmentDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;

    private Long appId;

    /** 原始文件名 */
    private String fileName;

    /** 类型：image / md / markdown / txt */
    private String fileType;

    /** MIME 类型 */
    private String mimeType;

    /** 文件大小（字节） */
    private Long fileSize;

    /** 图片访问地址（文本附件为 null） */
    private String url;

    /** 文本附件全文（图片为 null） */
    private String content;
}