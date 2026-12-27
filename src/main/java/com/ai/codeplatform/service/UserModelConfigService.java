package com.ai.codeplatform.service;

import com.ai.codeplatform.model.dto.modelconfig.ModelConfigAddRequest;
import com.ai.codeplatform.model.dto.modelconfig.ModelConfigUpdateRequest;
import com.ai.codeplatform.model.entity.UserModelConfig;
import com.ai.codeplatform.model.vo.ModelConfigVO;
import com.mybatisflex.core.service.IService;

import java.util.List;
import java.util.Map;

/**
 * 用户自定义模型配置 服务层。
 */
public interface UserModelConfigService extends IService<UserModelConfig> {

    /** 单个用户最多可保存的模型配置数 */
    int MAX_CONFIGS_PER_USER = 10;

    /**
     * 查询某用户的全部配置（默认配置在前，其余按创建时间倒序）。
     */
    List<UserModelConfig> listByUserId(Long userId);

    /**
     * 获取属于该用户的配置；不存在或不属于该用户时抛 {@code NOT_FOUND_ERROR}，
     * 不区分「不存在」与「属于别人」，避免泄露他人配置 id。
     */
    UserModelConfig getOwned(Long userId, Long id);

    /**
     * 按配置 id 取可用的配置（供模型解析器用，不校验归属；已逻辑删除的视为不存在）。
     */
    UserModelConfig getActiveForResolve(Long configId);

    /**
     * 解密配置中的 API Key（仅后端内部使用，禁止写日志、禁止返回前端）。
     */
    String decryptApiKey(UserModelConfig config);

    /**
     * 转为视图对象（Key 只返回脱敏串）。
     */
    ModelConfigVO toVO(UserModelConfig config);

    /**
     * 新增配置。
     */
    ModelConfigVO createConfig(Long userId, ModelConfigAddRequest request);

    /**
     * 更新配置；apiKey 为空表示不修改 Key，其余 null 字段不修改。
     */
    ModelConfigVO updateConfig(Long userId, ModelConfigUpdateRequest request);

    /**
     * 删除配置（逻辑删除）；若删的是默认配置则把剩余最新一条设为默认。
     */
    void deleteConfig(Long userId, Long id);

    /**
     * 设为默认配置（同一用户下唯一）。
     */
    ModelConfigVO setDefault(Long userId, Long id);

    /**
     * 记录连通性测试结果：状态、耗时、脱敏失败原因与探测能力。
     */
    void recordProbeResult(Long configId, boolean ok, Integer latencyMs,
                           String errorMessage, Map<String, Object> capabilities);

    /**
     * 规范化并校验 Base URL（供探测接口复用）。
     */
    String normalizeAndValidateBaseUrl(String rawBaseUrl);

    /**
     * 校验并序列化模型参数（白名单字段）。
     */
    String validateAndSerializeOptions(Map<String, Object> options);
}
