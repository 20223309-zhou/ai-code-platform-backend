package com.ai.codeplatform.model.dto.modelconfig;

import lombok.Data;

import java.io.Serializable;

/**
 * 模型探测请求：拉取远程模型列表 / 连通性测试共用。
 *
 * 两种用法：
 * 1. 已保存配置：只传 configId，后端从库中取 baseUrl / 密文 Key / modelName，
 *    同名字段若显式传入则以传入值为准（便于「改了但还没保存，先测一下」）；
 * 2. 未保存配置：传 baseUrl + apiKey（+ modelName），后端不落库直接代理探测。
 */
@Data
public class ModelProbeRequest implements Serializable {

    /** 已保存的配置 id（可选） */
    private Long configId;

    /** 协议类型，缺省 openai-compatible */
    private String provider;

    /** 接口 Base URL（configId 为空时必填） */
    private String baseUrl;

    /** API Key（configId 为空时必填；传了 configId 可留空复用库中 Key） */
    private String apiKey;

    /** 模型名（连通性测试必填；可覆盖配置中的模型名） */
    private String modelName;

    /** 是否执行深度能力探测（流式 + tools + 思考字段），默认 false */
    private Boolean probeCapabilities;
}
