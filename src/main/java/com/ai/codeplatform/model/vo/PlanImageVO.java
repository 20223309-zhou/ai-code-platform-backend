package com.ai.codeplatform.model.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 方案阶段已上传的参考图。
 *
 * 方案阶段为了给模型看图，图片必须先落到 COS（ImageContent 只接受 URL）。
 * 这里把「URL + 原始文件名」回传给前端，生成阶段直接复用该 URL，
 * 不再重复上传 —— 只传一次。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PlanImageVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 已上传到 COS 的图片地址 */
    private String url;

    /** 原始文件名（用于生成阶段附件留痕与展示） */
    private String fileName;
}
