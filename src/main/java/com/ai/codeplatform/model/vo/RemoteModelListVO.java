package com.ai.codeplatform.model.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 远程模型列表（由后端代理请求上游 /models 得到）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RemoteModelListVO implements Serializable {

    /** 可选的对话模型名列表（已过滤非对话类并去重排序） */
    private List<String> models;

    /** true 表示上游不支持 /models（或返回不可解析），前端应降级为手动输入模型名 */
    private Boolean fallback;

    /** 提示信息（脱敏） */
    private String message;
}
