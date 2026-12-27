package com.ai.codeplatform.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;
import com.ai.codeplatform.mapper.UserModelConfigMapper;
import com.ai.codeplatform.model.dto.modelconfig.ModelConfigAddRequest;
import com.ai.codeplatform.model.dto.modelconfig.ModelConfigUpdateRequest;
import com.ai.codeplatform.model.entity.UserModelConfig;
import com.ai.codeplatform.model.vo.ModelConfigVO;
import com.ai.codeplatform.service.UserModelConfigService;
import com.ai.codeplatform.utils.ModelSecretCipher;
import com.ai.codeplatform.utils.OutboundUrlGuard;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.shardingsphere.infra.hint.HintManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 用户自定义模型配置 服务层实现。
 */
@Slf4j
@Service
public class UserModelConfigServiceImpl extends ServiceImpl<UserModelConfigMapper, UserModelConfig>
        implements UserModelConfigService {

    private static final String DEFAULT_PROVIDER = "openai-compatible";
    private static final String STATUS_ACTIVE = "active";
    private static final String STATUS_INVALID = "invalid";

    private static final int MAX_NAME_LENGTH = 32;
    private static final int MAX_URL_LENGTH = 512;
    private static final int MAX_MODEL_NAME_LENGTH = 128;
    private static final int MAX_API_KEY_LENGTH = 512;
    private static final int MAX_ERROR_LENGTH = 500;

    /** 允许用户配置的模型参数白名单（与 ModelInstanceResolver 的读取字段一一对应） */
    private static final Set<String> ALLOWED_OPTION_KEYS = Set.of(
            "temperature", "topP", "maxTokens", "timeoutSeconds",
            "sendThinking", "returnThinking", "thinkingFieldName",
            "reasoningEffort", "parallelToolCalls", "strictTools",
            "accumulateToolCallId", "customHeaders", "customQueryParams"
    );

    @Resource
    private ModelSecretCipher modelSecretCipher;

    @Value("${app.model-config.allow-http:false}")
    private boolean allowHttp;

    @Override
    public List<UserModelConfig> listByUserId(Long userId) {
        return executeOnMaster(() -> listByUserIdInternal(userId));
    }

    private List<UserModelConfig> listByUserIdInternal(Long userId) {
        if (userId == null || userId <= 0) {
            return List.of();
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(UserModelConfig::getUserId, userId)
                .orderBy(UserModelConfig::getIsDefault, false)
                .orderBy(UserModelConfig::getCreateTime, false)
                .orderBy(UserModelConfig::getId, false);
        List<UserModelConfig> list = this.list(queryWrapper);
        return CollUtil.isEmpty(list) ? List.of() : list;
    }

    @Override
    public UserModelConfig getOwned(Long userId, Long id) {
        return executeOnMaster(() -> getOwnedInternal(userId, id));
    }

    private UserModelConfig getOwnedInternal(Long userId, Long id) {
        if (userId == null || id == null || id <= 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "模型配置不存在");
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(UserModelConfig::getId, id)
                .eq(UserModelConfig::getUserId, userId);
        UserModelConfig config = this.getOne(queryWrapper);
        if (config == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "模型配置不存在");
        }
        return config;
    }

    @Override
    public UserModelConfig getActiveForResolve(Long configId) {
        if (configId == null || configId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型配置 id 无效");
        }
        return executeOnMaster(() -> {
            UserModelConfig config = this.getById(configId);
            if (config == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "模型配置不存在或已删除");
            }
            return config;
        });
    }

    @Override
    public String decryptApiKey(UserModelConfig config) {
        if (config == null || StrUtil.isBlank(config.getApiKeyCipher())) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "模型配置缺少 API Key");
        }
        try {
            return modelSecretCipher.decrypt(config.getApiKeyCipher());
        } catch (IllegalStateException e) {
            log.error("解密用户模型 API Key 失败，configId: {}", config.getId());
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "模型密钥解密失败，请重新填写 API Key");
        }
    }

    @Override
    public ModelConfigVO toVO(UserModelConfig config) {
        ModelConfigVO vo = new ModelConfigVO();
        vo.setId(config.getId());
        vo.setName(config.getName());
        vo.setProvider(config.getProvider());
        vo.setBaseUrl(config.getBaseUrl());
        vo.setApiKeyMasked(config.getApiKeyMasked());
        vo.setModelName(config.getModelName());
        vo.setOptions(parseJsonMapQuietly(config.getOptionsJson()));
        vo.setCapabilities(parseJsonMapQuietly(config.getCapabilitiesJson()));
        vo.setIsDefault(Integer.valueOf(1).equals(config.getIsDefault()));
        vo.setStatus(config.getStatus());
        vo.setLastCheckAt(config.getLastCheckAt());
        vo.setLastLatencyMs(config.getLastLatencyMs());
        vo.setLastError(config.getLastError());
        vo.setCreateTime(config.getCreateTime());
        vo.setUpdateTime(config.getUpdateTime());
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ModelConfigVO createConfig(Long userId, ModelConfigAddRequest request) {
        return executeOnMaster(() -> doCreateConfig(userId, request));
    }

    private ModelConfigVO doCreateConfig(Long userId, ModelConfigAddRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请求参数不能为空");
        }
        if (countByUserId(userId) >= MAX_CONFIGS_PER_USER) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR,
                    "最多保存 " + MAX_CONFIGS_PER_USER + " 个模型配置，请先删除不用的配置");
        }
        String name = validateName(request.getName(), userId, null);
        String provider = validateProvider(request.getProvider());
        String baseUrl = normalizeAndValidateBaseUrl(request.getBaseUrl());
        String apiKey = validateApiKey(request.getApiKey(), true);
        String modelName = validateModelName(request.getModelName());
        String optionsJson = validateAndSerializeOptions(request.getOptions());

        boolean shouldDefault = Boolean.TRUE.equals(request.getIsDefault()) || countByUserId(userId) == 0;
        LocalDateTime now = LocalDateTime.now();
        UserModelConfig entity = UserModelConfig.builder()
                .userId(userId)
                .name(name)
                .provider(provider)
                .baseUrl(baseUrl)
                .apiKeyCipher(modelSecretCipher.encrypt(apiKey))
                .apiKeyMasked(modelSecretCipher.mask(apiKey))
                .modelName(modelName)
                .optionsJson(optionsJson)
                .isDefault(shouldDefault ? 1 : 0)
                .status(STATUS_ACTIVE)
                .isDelete(0)
                .createTime(now)
                .updateTime(now)
                .build();
        this.save(entity);
        if (shouldDefault) {
            clearOtherDefaults(userId, entity.getId());
        }
        // 直接用已写入的实体构造返回，不再事务内回查（事务内未提交，从库读不到）
        return toVO(entity);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ModelConfigVO updateConfig(Long userId, ModelConfigUpdateRequest request) {
        return executeOnMaster(() -> doUpdateConfig(userId, request));
    }

    private ModelConfigVO doUpdateConfig(Long userId, ModelConfigUpdateRequest request) {
        if (request == null || request.getId() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "配置 id 不能为空");
        }
        UserModelConfig existing = getOwnedInternal(userId, request.getId());
        boolean connectionChanged = false;

        if (request.getName() != null) {
            existing.setName(validateName(request.getName(), userId, existing.getId()));
        }
        if (request.getProvider() != null) {
            existing.setProvider(validateProvider(request.getProvider()));
        }
        if (request.getBaseUrl() != null) {
            String normalized = normalizeAndValidateBaseUrl(request.getBaseUrl());
            if (!normalized.equals(existing.getBaseUrl())) {
                connectionChanged = true;
            }
            existing.setBaseUrl(normalized);
        }
        if (StrUtil.isNotBlank(request.getApiKey())) {
            String apiKey = validateApiKey(request.getApiKey(), true);
            existing.setApiKeyCipher(modelSecretCipher.encrypt(apiKey));
            existing.setApiKeyMasked(modelSecretCipher.mask(apiKey));
            connectionChanged = true;
        }
        if (request.getModelName() != null) {
            String modelName = validateModelName(request.getModelName());
            if (!modelName.equals(existing.getModelName())) {
                connectionChanged = true;
                existing.setModelName(modelName);
            }
        }
        if (request.getOptions() != null) {
            existing.setOptionsJson(validateAndSerializeOptions(request.getOptions()));
        }
        if (connectionChanged) {
            // 连接参数变了，旧的探测结论不再可信，等下次测试再更新
            existing.setStatus(STATUS_ACTIVE);
            existing.setLastError(null);
        }
        boolean makeDefault = Boolean.TRUE.equals(request.getIsDefault());
        if (makeDefault) {
            existing.setIsDefault(1);
        }
        existing.setUpdateTime(LocalDateTime.now());
        this.updateById(existing);
        if (makeDefault) {
            clearOtherDefaults(userId, existing.getId());
        }
        return toVO(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteConfig(Long userId, Long id) {
        executeOnMaster(() -> {
            UserModelConfig config = getOwnedInternal(userId, id);
            this.removeById(config.getId());
            if (Integer.valueOf(1).equals(config.getIsDefault())) {
                UserModelConfig next = listByUserIdInternal(userId).stream().findFirst().orElse(null);
                if (next != null) {
                    next.setIsDefault(1);
                    next.setUpdateTime(LocalDateTime.now());
                    this.updateById(next);
                }
            }
            return null;
        });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ModelConfigVO setDefault(Long userId, Long id) {
        return executeOnMaster(() -> {
            UserModelConfig config = getOwnedInternal(userId, id);
            config.setIsDefault(1);
            config.setUpdateTime(LocalDateTime.now());
            this.updateById(config);
            clearOtherDefaults(userId, config.getId());
            return toVO(config);
        });
    }

    @Override
    public void recordProbeResult(Long configId, boolean ok, Integer latencyMs,
                                  String errorMessage, Map<String, Object> capabilities) {
        if (configId == null || configId <= 0) {
            return;
        }
        try {
            executeOnMaster(() -> {
                UserModelConfig config = this.getById(configId);
                if (config == null) {
                    return null;
                }
                config.setStatus(ok ? STATUS_ACTIVE : STATUS_INVALID);
                config.setLastCheckAt(LocalDateTime.now());
                config.setLastLatencyMs(latencyMs);
                config.setLastError(ok ? null : StrUtil.maxLength(StrUtil.blankToDefault(errorMessage, "连通性测试失败"), MAX_ERROR_LENGTH));
                if (capabilities != null && !capabilities.isEmpty()) {
                    config.setCapabilitiesJson(JSONUtil.toJsonStr(capabilities));
                }
                config.setUpdateTime(LocalDateTime.now());
                this.updateById(config);
                return null;
            });
        } catch (Exception e) {
            log.warn("记录模型连通性测试结果失败（不影响测试返回），configId: {}, 原因: {}", configId, e.toString());
        }
    }

    /**
     * 强制本次线程内的 SQL 走主库。
     *
     * 为什么必须：分片配置里读走从库、写走主库。本服务的创建 / 更新 / 设默认 / 测试回写
     * 都在「写后立刻读」或事务内操作，事务内新写入的行主库尚未提交，若读请求被路由到从库
     * 会查不到（曾导致 createConfig 中 getById 返回 null 抛 NPE 500）；即使不在事务里，
     * 从库延迟也会读到旧数据（例如刚设默认后列表仍显示旧默认）。
     */
    private <T> T executeOnMaster(Supplier<T> action) {
        HintManager hintManager = HintManager.getInstance();
        try {
            hintManager.setWriteRouteOnly();
            return action.get();
        } finally {
            hintManager.close();
        }
    }

    @Override
    public String normalizeAndValidateBaseUrl(String rawBaseUrl) {
        URI uri = OutboundUrlGuard.validateBaseUrl(rawBaseUrl, allowHttp);
        String normalized = OutboundUrlGuard.normalizeBaseUrl(uri);
        if (normalized.length() > MAX_URL_LENGTH) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "Base URL 过长");
        }
        return normalized;
    }

    @Override
    public String validateAndSerializeOptions(Map<String, Object> options) {
        if (options == null || options.isEmpty()) {
            return null;
        }
        JSONObject clean = new JSONObject();
        for (Map.Entry<String, Object> entry : options.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (value == null) {
                continue;
            }
            if (!ALLOWED_OPTION_KEYS.contains(key)) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "不支持的模型参数：" + key);
            }
            switch (key) {
                case "temperature" -> clean.set(key, toDoubleInRange(key, value, 0, 2));
                case "topP" -> clean.set(key, toDoubleInRange(key, value, 0, 1));
                case "maxTokens" -> clean.set(key, toIntInRange(key, value, 1, 1_000_000));
                case "timeoutSeconds" -> clean.set(key, toIntInRange(key, value, 5, 600));
                case "sendThinking", "returnThinking", "parallelToolCalls", "strictTools", "accumulateToolCallId" ->
                        clean.set(key, toBoolean(key, value));
                case "thinkingFieldName" -> {
                    String field = StrUtil.trim(String.valueOf(value));
                    if (!field.matches("[a-zA-Z0-9_]{1,64}")) {
                        throw new BusinessException(ErrorCode.PARAMS_ERROR, "thinkingFieldName 格式无效");
                    }
                    clean.set(key, field);
                }
                case "reasoningEffort" -> {
                    String effort = StrUtil.trim(String.valueOf(value));
                    if (!Set.of("minimal", "low", "medium", "high", "none").contains(effort)) {
                        throw new BusinessException(ErrorCode.PARAMS_ERROR,
                                "reasoningEffort 只能是 minimal / low / medium / high / none");
                    }
                    clean.set(key, effort);
                }
                case "customHeaders", "customQueryParams" -> clean.set(key, toStringMap(key, value));
                default -> throw new BusinessException(ErrorCode.PARAMS_ERROR, "不支持的模型参数：" + key);
            }
        }
        return clean.isEmpty() ? null : clean.toString();
    }

    // ------------------------------------------------------------------ 内部校验

    private long countByUserId(Long userId) {
        QueryWrapper queryWrapper = QueryWrapper.create().eq(UserModelConfig::getUserId, userId);
        return this.count(queryWrapper);
    }

    private void clearOtherDefaults(Long userId, Long keepId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(UserModelConfig::getUserId, userId)
                .eq(UserModelConfig::getIsDefault, 1)
                .ne(UserModelConfig::getId, keepId);
        List<UserModelConfig> others = this.list(queryWrapper);
        if (CollUtil.isEmpty(others)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (UserModelConfig other : others) {
            other.setIsDefault(0);
            other.setUpdateTime(now);
            this.updateById(other);
        }
    }

    private String validateName(String rawName, Long userId, Long excludeId) {
        String name = StrUtil.trim(rawName);
        if (StrUtil.isBlank(name)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "配置名称不能为空");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "配置名称不能超过 " + MAX_NAME_LENGTH + " 个字符");
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq(UserModelConfig::getUserId, userId)
                .eq(UserModelConfig::getName, name);
        if (excludeId != null) {
            queryWrapper.ne(UserModelConfig::getId, excludeId);
        }
        if (this.count(queryWrapper) > 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "已存在同名配置：" + name);
        }
        return name;
    }

    private String validateProvider(String rawProvider) {
        String provider = StrUtil.isBlank(rawProvider) ? DEFAULT_PROVIDER : StrUtil.trim(rawProvider).toLowerCase();
        if (!DEFAULT_PROVIDER.equals(provider)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "暂只支持 openai-compatible 协议");

        }
        return provider;
    }

    private String validateApiKey(String rawApiKey, boolean required) {
        String apiKey = StrUtil.trim(rawApiKey);
        if (StrUtil.isBlank(apiKey)) {
            if (required) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "API Key 不能为空");
            }
            return null;
        }
        if (apiKey.length() > MAX_API_KEY_LENGTH) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "API Key 过长");
        }
        if (apiKey.chars().anyMatch(Character::isWhitespace)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "API Key 不能包含空白字符");
        }
        return apiKey;
    }

    private String validateModelName(String rawModelName) {
        String modelName = StrUtil.trim(rawModelName);
        if (StrUtil.isBlank(modelName)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型名不能为空");
        }
        if (modelName.length() > MAX_MODEL_NAME_LENGTH) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "模型名过长");
        }
        return modelName;
    }

    private Double toDoubleInRange(String key, Object value, double min, double max) {
        try {
            double d = value instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(value));
            if (Double.isNaN(d) || d < min || d > max) {
                throw new NumberFormatException();
            }
            return d;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR,
                    key + " 必须是 " + min + " ~ " + max + " 之间的数字");
        }
    }

    private Integer toIntInRange(String key, Object value, int min, int max) {
        try {
            int i = value instanceof Number n ? n.intValue() : Integer.parseInt(String.valueOf(value));
            if (i < min || i > max) {
                throw new NumberFormatException();
            }
            return i;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR,
                    key + " 必须是 " + min + " ~ " + max + " 之间的整数");
        }
    }

    private Boolean toBoolean(String key, Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.intValue() != 0;
        }
        String s = String.valueOf(value);
        if ("true".equalsIgnoreCase(s) || "false".equalsIgnoreCase(s)) {
            return Boolean.parseBoolean(s);
        }
        throw new BusinessException(ErrorCode.PARAMS_ERROR, key + " 必须是布尔值");
    }

    private Map<String, String> toStringMap(String key, Object value) {
        if (!(value instanceof Map<?, ?> rawMap)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, key + " 必须是键值对象");
        }
        if (rawMap.size() > 10) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, key + " 最多 10 项");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
            String k = StrUtil.trim(String.valueOf(entry.getKey()));
            String v = entry.getValue() == null ? "" : String.valueOf(entry.getValue());
            if (StrUtil.isBlank(k) || k.length() > 64 || v.length() > 512
                    || k.contains("\r") || k.contains("\n") || v.contains("\r") || v.contains("\n")) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, key + " 含非法键值");
            }
            if ("authorization".equalsIgnoreCase(k) || "host".equalsIgnoreCase(k)
                    || "content-length".equalsIgnoreCase(k)) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, key + " 不允许覆盖 " + k + " 请求头");
            }
            result.put(k, v);
        }
        return result;
    }

    private Map<String, Object> parseJsonMapQuietly(String json) {
        if (StrUtil.isBlank(json)) {
            return new LinkedHashMap<>();
        }
        try {
            JSONObject obj = JSONUtil.parseObj(json);
            Map<String, Object> map = new LinkedHashMap<>();
            for (String key : obj.keySet()) {
                map.put(key, obj.get(key));
            }
            return map;
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }
}
