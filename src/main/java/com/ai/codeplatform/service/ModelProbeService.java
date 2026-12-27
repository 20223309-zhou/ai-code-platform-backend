package com.ai.codeplatform.service;

import com.ai.codeplatform.model.dto.modelconfig.ModelProbeRequest;
import com.ai.codeplatform.model.vo.ModelConnectivityVO;
import com.ai.codeplatform.model.vo.RemoteModelListVO;

/**
 * 用户自定义模型探测服务：代理由后端发起，避免前端直连暴露 Key 与 CORS 问题。
 */
public interface ModelProbeService {

    /**
     * 拉取上游可用模型列表（GET {baseUrl}/models）；上游不支持时返回 fallback=true。
     */
    RemoteModelListVO fetchRemoteModels(Long userId, ModelProbeRequest request);

    /**
     * 测试连通性（最小对话请求，可选深度能力探测）。
     */
    ModelConnectivityVO testConnectivity(Long userId, ModelProbeRequest request);
}
