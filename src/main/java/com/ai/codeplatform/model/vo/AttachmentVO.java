package com.ai.codeplatform.model.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 用户端可见的附件信息（不含文本全文，只在需要时单独取 content）。
 * 列表接口返回附件元数据用于展示「这条提示词带了哪些文件」；
 * 文本全文放在 {@link #content}，体积大，故列表场景按需裁剪（默认不返回全文）。
 */
@Data
public class AttachmentVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;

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

    /** 文本附件内容（列表场景默认不填充，置 null 以免刷屏；按需详情接口再返回） */
    private String content;
}